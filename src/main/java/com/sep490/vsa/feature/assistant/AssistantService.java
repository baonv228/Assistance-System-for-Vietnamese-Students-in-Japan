package com.sep490.vsa.feature.assistant;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sep490.vsa.common.exception.ApiException;
import com.sep490.vsa.common.security.AppUserPrincipal;
import com.sep490.vsa.common.settings.SystemSettings;
import com.sep490.vsa.feature.assistant.AssistantDtos.Amount;
import com.sep490.vsa.feature.assistant.AssistantDtos.AskRequest;
import com.sep490.vsa.feature.assistant.AssistantDtos.AskResult;
import com.sep490.vsa.feature.assistant.AssistantDtos.Citation;
import com.sep490.vsa.feature.assistant.AssistantDtos.Conversation;
import com.sep490.vsa.feature.assistant.AssistantDtos.ConversationPage;
import com.sep490.vsa.feature.assistant.AssistantDtos.ConversationSummary;
import com.sep490.vsa.feature.assistant.AssistantDtos.Deadline;
import com.sep490.vsa.feature.assistant.AssistantDtos.Document;
import com.sep490.vsa.feature.assistant.AssistantDtos.DocumentRequest;
import com.sep490.vsa.feature.assistant.AssistantDtos.FeedbackRequest;
import com.sep490.vsa.feature.assistant.AssistantDtos.FeedbackResult;
import com.sep490.vsa.feature.assistant.AssistantDtos.Limits;
import com.sep490.vsa.feature.assistant.AssistantDtos.Message;
import com.sep490.vsa.feature.assistant.AssistantDtos.Overview;
import com.sep490.vsa.feature.assistant.AssistantDtos.RetrievalHit;
import com.sep490.vsa.feature.assistant.AssistantDtos.StoredCitation;
import com.sep490.vsa.feature.assistant.AssistantRepository.ConversationRow;
import com.sep490.vsa.feature.assistant.AssistantRepository.MessageRow;
import com.sep490.vsa.feature.assistant.AssistantRepository.NewMessage;
import com.sep490.vsa.feature.assistant.AssistantRepository.Usage;
import com.sep490.vsa.feature.assistant.ai.AssistantLlm;
import com.sep490.vsa.feature.assistant.ai.AssistantLlm.LlmAnswer;
import com.sep490.vsa.feature.assistant.ai.AssistantLlm.LlmRequest;
import com.sep490.vsa.feature.assistant.ai.AssistantLlm.Part;
import com.sep490.vsa.feature.assistant.ai.AssistantLlm.Turn;
import com.sep490.vsa.feature.assistant.ai.LlmException;
import com.sep490.vsa.feature.assistant.ai.LlmRequestException;
import com.sep490.vsa.feature.assistant.knowledge.KnowledgeText;
import com.sep490.vsa.feature.assistant.knowledge.Retriever;
import com.sep490.vsa.feature.assistant.knowledge.Retriever.RetrievalResult;
import com.sep490.vsa.feature.assistant.knowledge.Retriever.RetrievedChunk;
import com.sep490.vsa.feature.emergency.EmergencyDtos.Contact;
import com.sep490.vsa.feature.emergency.EmergencyDtos.PublicList;
import com.sep490.vsa.feature.emergency.EmergencyService;
import com.sep490.vsa.feature.media.InvalidMediaException;
import com.sep490.vsa.feature.media.MediaService;
import com.sep490.vsa.feature.media.MediaService.Prepared;
import com.sep490.vsa.feature.quest.MemberGuard;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

import java.text.Normalizer;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Trợ lý Senpai for Members (role USER, ACTIVE): questions answered only from the moderated knowledge base (Cẩm nang,
 * FAQ, Moderators' documents) with numbered sources, and photos of Japanese letters read and explained in Vietnamese.
 * Rules in docs/assistant/assistant-design.md §6.
 * <p>
 * A question runs in three steps, so no transaction is open while the model is asked: (1) a short READ COMMITTED
 * transaction locks the users row, checks the conversation and counts the question on the day's usage row (locked
 * FOR UPDATE, so parallel requests of one Member are counted one after the other); (2) retrieval and the model, outside
 * any transaction; (3) a second short transaction stores the question and the answer, and gives the question back when
 * no request went out to the model ({@link Composed#refund}). When nothing could be stored (the conversation or the
 * account changed meanwhile, a database error), the question is given back too. One question or letter at a time per
 * Member (in memory, one server).
 */
@Service
public class AssistantService {

    private static final Logger log = LoggerFactory.getLogger(AssistantService.class);

    static final String QUESTIONS_PER_DAY = "assistant_questions_per_day";
    static final String DOCUMENTS_PER_DAY = "assistant_documents_per_day";
    static final String KEEP_DAYS = "assistant_keep_days";
    static final int QUESTIONS_PER_DAY_DEFAULT = 30;
    static final int DOCUMENTS_PER_DAY_DEFAULT = 5;
    static final int KEEP_DAYS_DEFAULT = 30;

    static final ZoneId JAPAN = ZoneId.of("Asia/Tokyo");
    static final int QUESTION_MIN = 2;
    static final int QUESTION_MAX = 500;
    static final int TITLE_MAX = 80;
    static final int CONVERSATION_MAX_MESSAGES = 100;
    static final int PAGE_SIZE = 20;
    static final int PAGE_MAX = 199;
    /** Passages asked of the retriever for a question, and for the sources of a letter. */
    static final int TOP_K = 5;
    /** A question about several things ({@link QuestionParts}): passages added for each, and given in all. */
    static final int PART_PASSAGES = 3;
    static final int PARTS_TOP_K = 9;
    static final int RELATED_K = 3;
    /** Earlier question/answer pairs sent to the model (context only, their markers removed). */
    static final int HISTORY_PAIRS = 2;
    static final int ANSWER_MAX = 2_500;
    /** An answer about a letter may hold its whole translation and Japanese text (each kept to 3,500). */
    static final int LETTER_ANSWER_MAX = 7_500;
    static final int FOLLOW_UPS_MAX = 3;
    static final int FOLLOW_UP_MAX = 150;
    /** Without a key: the top passages quoted, each cut to about this many characters. */
    static final int QUOTED_PASSAGES = 2;
    static final int QUOTE_CHARS = 300;
    static final int PHOTOS_MAX = 3;
    static final long PHOTO_MAX_BYTES = 15L * 1024 * 1024;

    static final String QUESTION_RULE = "Câu hỏi cần từ 2 đến 500 ký tự.";
    static final String ONE_AT_A_TIME = "Bạn đợi câu trả lời trước xong đã nhé.";
    static final String CONVERSATION_NOT_FOUND = "Không tìm thấy cuộc trò chuyện.";
    static final String CONVERSATION_FULL = "Cuộc trò chuyện đã dài, bạn hãy bắt đầu cuộc mới nhé.";
    static final String MESSAGE_NOT_FOUND = "Không tìm thấy tin nhắn.";
    static final String FEEDBACK_RULE = "Giá trị đánh giá không hợp lệ.";
    /** Readings of letters take no 👍/👎: the Moderators' list of gaps must never show a personal letter. */
    static final String FEEDBACK_TEXT_ONLY = "Chỉ đánh giá được câu trả lời cho câu hỏi.";
    static final String DOCUMENTS_OFF = "Chức năng đọc giấy tờ đang tắt.";
    static final String DOCUMENTS_NEED_AI = "Chức năng đọc giấy tờ cần kết nối AI, hiện chưa bật.";
    static final String PHOTOS_COUNT_RULE = "Hãy chọn từ 1 đến 3 ảnh giấy tờ.";
    static final String PHOTO_RULE = "Mỗi ảnh là JPG hoặc PNG, không quá 15 MB.";

    static final String NOT_FOUND_TEXT = "Mình chưa tìm thấy thông tin này trong Cẩm nang và Câu hỏi thường gặp của"
            + " Senpai ơi. Bạn có thể đặt câu hỏi cho cộng đồng ở Hỏi-Đáp nhé.";
    static final String BUSY_TEXT = "Trợ lý đang bận, bạn thử lại sau ít phút nhé.";
    /** The server has just started and its knowledge base is not loaded yet: never "chưa tìm thấy", never counted. */
    static final String STARTING_TEXT = "Trợ lý đang khởi động nên chưa tra được tài liệu. Bạn thử lại sau ít phút nhé,"
            + " câu này không tính vào lượt hỏi hôm nay.";
    static final String EMERGENCY_STARTING_TEXT = "Trợ lý đang khởi động nên chưa tra được tài liệu. Nếu bạn hoặc ai đó"
            + " đang gặp nguy hiểm, hãy gọi ngay các số khẩn cấp ở trên: 110 (cảnh sát), 119 (cấp cứu, cứu hỏa).";
    static final String ERROR_TEXT = "Trợ lý gặp lỗi khi soạn câu trả lời, bạn thử lại nhé.";
    static final String REFUSED_TEXT = "Trợ lý không trả lời được câu hỏi này. Nếu bạn hoặc ai đó đang gặp nguy hiểm,"
            + " hãy gọi ngay 110 (cảnh sát) hoặc 119 (cấp cứu, cứu hỏa).";
    static final String QUOTED_INTRO = "Mình tìm thấy trong tài liệu của Senpai ơi:";
    /** Every model is busy but the search is sure: the passages are quoted, the question offered again. */
    static final String BUSY_QUOTED_INTRO = "Trợ lý AI đang quá tải nên chưa soạn được câu trả lời. Đây là đoạn tài"
            + " liệu liên quan nhất của Senpai ơi (bấm câu hỏi bên dưới để hỏi lại sau ít phút):";
    /** A question without a word of a subject ("đi", "người", "???") that found nothing: asked to say more. */
    static final String CLARIFY_TEXT = "Câu này hơi ngắn nên mình chưa rõ bạn muốn hỏi gì. Bạn viết cụ thể hơn giúp"
            + " mình nhé, ví dụ “đổ rác ngày nào”, “gia hạn visa cần gì” hay “mất thẻ cư trú thì làm sao”.";
    /** A question that names only an aspect ({@link AskedSubject}) with nothing asked before it: asked back. */
    static final String WHICH_CARD_TEXT = "Bạn đang nói tới thẻ nào (thẻ cư trú, thẻ bảo hiểm, thẻ ngân hàng…) và thẻ"
            + " bị sao: mất, sắp hết hạn, hỏng hay sai thông tin? Bạn viết rõ hơn một chút để mình tìm đúng hướng dẫn"
            + " nhé.";
    static final List<String> WHICH_CARD_QUESTIONS = List.of("Mất thẻ cư trú thì làm gì?",
            "Thẻ cư trú sắp hết hạn thì cần làm gì?", "Mở tài khoản ngân hàng cần giấy tờ gì?");
    static final String WHICH_MATTER_TEXT = "Bạn đang hỏi về việc gì? Ví dụ: gia hạn visa, xin cấp lại thẻ cư trú, đăng"
            + " ký địa chỉ hay mở tài khoản ngân hàng. Bạn viết rõ hơn một chút để mình tìm đúng hướng dẫn nhé.";
    static final List<String> WHICH_MATTER_QUESTIONS = List.of("Gia hạn visa cần chuẩn bị gì?",
            "Mất thẻ cư trú thì làm gì?", "Mở tài khoản ngân hàng cần giấy tờ gì?");
    /** The name of the immigration information line in the "Khẩn cấp" list ({@link AssistantLimits}). */
    private static final String IMMIGRATION_LINE = "Xuất nhập cảnh";
    /** NOT_FOUND of a message about an emergency: the emergency card with 110 / 119 is shown above it. */
    static final String EMERGENCY_NOT_FOUND_TEXT = "Mình chưa tìm thấy hướng dẫn cho đúng trường hợp này trong Cẩm"
            + " nang. Nếu bạn hoặc ai đó đang gặp nguy hiểm, hãy gọi ngay các số khẩn cấp ở trên: 110 (cảnh sát), 119"
            + " (cấp cứu, cứu hỏa).";
    /**
     * NOT_FOUND of a question asked after a letter was read in the conversation: the photos are not kept, so the
     * member is told how to have them read again (the page shows no "Đặt câu hỏi cho cộng đồng" there).
     */
    static final String LETTER_NOT_FOUND_TEXT = "Mình chưa tìm thấy câu trả lời trong phần đã đọc được từ giấy tờ bạn"
            + " gửi, cũng như trong Cẩm nang và Câu hỏi thường gặp của Senpai ơi. Ảnh giấy tờ không được lưu lại: nếu"
            + " cần đọc lại, bạn gửi lại ảnh rõ hơn (mỗi trang một ảnh) nhé.";
    /** The model of the answers the assistant writes itself (small talk, asking to say more). */
    static final String OWN_MODEL = "none";
    static final String ID_CARD_TEXT = "Vì an toàn, Trợ lý không đọc ảnh thẻ cư trú, thẻ My Number hay hộ chiếu. Bạn"
            + " hãy che thông tin cá nhân hoặc chụp giấy tờ khác nhé.";
    static final String NOT_DOCUMENT_TEXT = "Ảnh này không giống giấy tờ, thư hay hóa đơn. Bạn chụp lại rõ hơn nhé.";
    static final String DOCUMENT_BLOCKED_TEXT = "Trợ lý không đọc được ảnh này. Bạn thử chụp lại hoặc chọn ảnh khác"
            + " nhé.";
    static final String DOCUMENT_EMPTY_SUMMARY = "Mình đã đọc giấy tờ, bạn xem chi tiết bên dưới nhé.";
    static final String DOCUMENT_UNREAD_TEXT = "Trợ lý chưa đọc được nội dung giấy tờ này. Bạn thử chụp lại rõ hơn"
            + " hoặc thử lại sau ít phút nhé.";
    static final String DOCUMENT_TITLE = "Đọc giấy tờ";

    static final List<String> SUGGESTIONS = List.of(
            "Mất thẻ cư trú thì làm gì?",
            "Mới sang Nhật cần đăng ký địa chỉ ở đâu?",
            "Du học sinh được làm thêm bao nhiêu giờ?",
            "Cách phân loại rác ở Nhật?",
            "Gia hạn visa cần chuẩn bị gì?",
            "Gặp động đất thì nên làm gì?");

    /** Caps of what a letter's reading may hold (characters / entries). */
    private static final int DOC_SHORT = 200;
    private static final int DOC_ITEM = 300;
    private static final int DOC_SUMMARY = 1_500;
    /** The model is asked for at most {@link AssistantPrompts#DOCUMENT_TEXT_MAX}; a little more is kept. */
    private static final int DOC_TRANSLATION = 3_500;
    private static final int DOC_ORIGINAL = 3_500;
    private static final int DOC_LIST = 10;
    private static final int DOC_ACTIONS = 8;
    private static final Set<String> URGENCIES = Set.of("LOW", "MEDIUM", "HIGH");

    private static final Pattern INVISIBLE = Pattern.compile("[\\u200B-\\u200D\\u2060\\uFEFF]");
    private static final Pattern SPACES = Pattern.compile("[\\s\\p{Z}]+");
    /** "[1, 2]", "[1;3]", "［2］": lists of markers, full-width brackets. */
    private static final Pattern MARKER_LIST = Pattern.compile("[\\[［]\\s*(\\d{1,3}(?:\\s*[,;，、]\\s*\\d{1,3})+)\\s*[\\]］]");
    private static final Pattern WIDE_MARKER = Pattern.compile("［\\s*(\\d{1,3})\\s*］");
    private static final Pattern MARKER = Pattern.compile("[ \\t\\u00A0]*\\[(\\d{1,3})]");
    private static final Pattern REPEATED_MARKER = Pattern.compile("(\\[\\d+])(?:\\1)+");
    private static final Pattern ANY_MARKER = Pattern.compile("\\s*[\\[［]\\s*\\d{1,3}(?:\\s*[,;，、]\\s*\\d{1,3})*\\s*[\\]］]");
    private static final Pattern BULLET = Pattern.compile("(?m)^[ \\t]*[*•+·][ \\t]+");
    /** A list the model wrote on one line ("… các bước sau: - Kiểm tra … [1]. - Hỏi …"). */
    private static final Pattern INLINE_BULLET = Pattern.compile("(?<=[.:;\\]])[ \\t]+- (?=\\p{Lu})");
    private static final Pattern HEADING = Pattern.compile("(?m)^[ \\t]*#{1,6}[ \\t]+");
    private static final Pattern EMPHASIS = Pattern.compile("\\*\\*|__");
    private static final Pattern BLANK_LINES = Pattern.compile("\\n{3,}");
    private static final Pattern TRAILING_SPACES = Pattern.compile("(?m)[ \\t]+$");

    private static final TypeReference<List<StoredCitation>> CITATIONS = new TypeReference<>() {
    };

    private final AssistantRepository repository;
    private final AssistantLlm llm;
    private final Retriever retriever;
    private final MemberGuard guard;
    private final SystemSettings settings;
    private final MediaService media;
    private final EmergencyService emergencyContacts;
    private final ObjectMapper json;
    private final Clock clock;
    private final TransactionTemplate tx;
    /** Members with a question or a letter on its way (one at a time each). */
    private final Set<Long> working = ConcurrentHashMap.newKeySet();
    private final JsonNode chatSchema;
    private final JsonNode documentSchema;

    public AssistantService(AssistantRepository repository, AssistantLlm llm, Retriever retriever, MemberGuard guard,
                            SystemSettings settings, MediaService media, EmergencyService emergencyContacts,
                            ObjectMapper json, Clock clock, PlatformTransactionManager transactionManager) {
        this.repository = repository;
        this.llm = llm;
        this.retriever = retriever;
        this.guard = guard;
        this.settings = settings;
        this.media = media;
        this.emergencyContacts = emergencyContacts;
        this.json = json;
        this.clock = clock;
        this.tx = new TransactionTemplate(transactionManager);
        this.tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        this.chatSchema = AssistantPrompts.chatSchema(json);
        this.documentSchema = AssistantPrompts.documentSchema(json);
    }

    // ================================================================ reads

    public Overview overview(AppUserPrincipal me) {
        long userId = guard.member(me);
        boolean ai = llm.aiEnabled();
        Limits limits = limits(userId);
        return new Overview(ai, ai && limits.documentsPerDay() > 0, limits, keepDays(), SUGGESTIONS,
                repository.conversations(userId, 0, PAGE_SIZE));
    }

    public ConversationPage conversations(AppUserPrincipal me, int page) {
        long userId = guard.member(me);
        int safePage = Math.max(0, Math.min(PAGE_MAX, page));
        List<ConversationSummary> rows = repository.conversations(userId, safePage * PAGE_SIZE, PAGE_SIZE + 1);
        boolean more = rows.size() > PAGE_SIZE;
        return new ConversationPage(more ? rows.subList(0, PAGE_SIZE) : rows, safePage, more && safePage < PAGE_MAX);
    }

    public Conversation conversation(AppUserPrincipal me, long id) {
        long userId = guard.member(me);
        ConversationRow row = repository.conversation(id).filter(c -> c.userId() == userId)
                .orElseThrow(() -> notFound(CONVERSATION_NOT_FOUND));
        return new Conversation(row.id(), row.title(), repository.messages(row.id()).stream().map(this::view).toList());
    }

    // ================================================================ writes

    public void deleteConversation(AppUserPrincipal me, long id) {
        long userId = guard.member(me);
        Boolean deleted = tx.execute(status -> {
            guard.lockUserRow(userId);
            return repository.deleteConversation(id, userId);
        });
        if (!Boolean.TRUE.equals(deleted)) {
            throw notFound(CONVERSATION_NOT_FOUND);
        }
    }

    public FeedbackResult feedback(AppUserPrincipal me, long messageId, FeedbackRequest request) {
        long userId = guard.member(me);
        Integer value = request == null ? null : request.value();
        if (value == null || (value != 1 && value != -1 && value != 0)) {
            throw ApiException.invalid(FEEDBACK_RULE, Map.of("value", FEEDBACK_RULE));
        }
        Integer stored = value == 0 ? null : value;
        tx.executeWithoutResult(status -> {
            AssistantRepository.MessageOwner message = repository.messageOwner(messageId)
                    .filter(m -> m.userId() == userId && "ASSISTANT".equals(m.role()))
                    .orElseThrow(() -> notFound(MESSAGE_NOT_FOUND));
            if (!"TEXT".equals(message.kind())) {
                throw ApiException.badRequest(FEEDBACK_TEXT_ONLY);
            }
            repository.setFeedback(messageId, stored, now());
        });
        return new FeedbackResult(stored);
    }

    /** A Member's question: counted, answered from the knowledge base, stored with its answer. */
    public AskResult ask(AppUserPrincipal me, AskRequest request) {
        long userId = guard.member(me);
        String question = question(request == null ? null : request.question());
        Long conversationId = request == null ? null : request.conversationId();
        // Small talk ("chào", "cảm ơn") is answered without the knowledge base or the model: never counted
        boolean free = smallTalk(question) != null;
        enter(userId);
        try {
            LocalDate day = today();
            int perDay = questionsPerDay();
            History history = tx.execute(status -> {
                guard.lockUserRow(userId);
                History found = conversationId == null ? History.NONE : history(checkConversation(userId,
                        conversationId));
                if (free) {
                    return found;
                }
                Usage usage = repository.lockUsage(userId, day);
                if (usage.questions() >= perDay) {
                    throw ApiException.tooManyRequests("Bạn đã hỏi đủ " + perDay + " câu hôm nay. Hẹn bạn ngày mai nhé.");
                }
                repository.addQuestions(userId, day, 1);
                return found;
            });
            Counter counter = free ? (user, date, delta) -> { } : repository::addQuestions;
            AskResult stored;
            try {
                Composed answer = compose(question, history);
                stored = store(userId, conversationId, day, "TEXT", question, title(question), answer, counter);
            } catch (RuntimeException e) {
                if (!free) {
                    giveBack(userId, day, repository::addQuestions);
                }
                throw e;
            }
            return withLimits(stored, userId);
        } finally {
            working.remove(userId);
        }
    }

    /**
     * The answer a Member would get to this question as a new conversation, for the Moderators' "Thử hỏi": the same
     * retrieval, model and checks, nothing stored or counted (the model's request is still counted in usage_counters).
     */
    public Message preview(String question) {
        return preview(question, null);
    }

    /**
     * As {@link #preview(String)}, for a question asked right after {@code previousQuestion} in a conversation (the
     * evaluation's follow-ups): searched as the assistant searches it ({@link FollowUpSearch}); the earlier answer is not
     * sent to the model.
     */
    public Message preview(String question, String previousQuestion) {
        String asked = question(question);
        String previous = tidy(previousQuestion);
        Composed answer = compose(asked, new History(List.of(), previous.isEmpty() ? null : previous, null));
        return new Message(null, "ASSISTANT", "TEXT", answer.text(), answer.answerType(), answer.emergency(),
                answer.citations().stream().map(StoredCitation::view).toList(), answer.followUps(), null, null, now());
    }

    /**
     * Photos (1–3) of one Japanese letter read and explained. The photos are re-encoded in memory and dropped after
     * the request: nothing of them is stored, only the reading (personal numbers masked).
     */
    public AskResult readDocument(AppUserPrincipal me, DocumentRequest request, List<MultipartFile> photos) {
        long userId = guard.member(me);
        int perDay = documentsPerDay();
        if (perDay <= 0) {
            throw ApiException.forbidden(DOCUMENTS_OFF);
        }
        if (!llm.aiEnabled()) {
            throw ApiException.badRequest(DOCUMENTS_NEED_AI);
        }
        List<MultipartFile> files = photos == null ? List.of()
                : photos.stream().filter(f -> f != null && !f.isEmpty()).toList();
        if (files.isEmpty() || files.size() > PHOTOS_MAX) {
            throw ApiException.invalid(PHOTOS_COUNT_RULE, Map.of("photos", PHOTOS_COUNT_RULE));
        }
        for (MultipartFile file : files) {
            String type = file.getContentType();
            boolean image = type == null || type.toLowerCase(Locale.ROOT).startsWith("image/")
                    || type.equalsIgnoreCase("application/octet-stream");
            if (!image || file.getSize() > PHOTO_MAX_BYTES) {
                throw ApiException.invalid(PHOTO_RULE, Map.of("photos", PHOTO_RULE));
            }
        }
        Long conversationId = request == null ? null : request.conversationId();
        enter(userId);
        try {
            List<Prepared> prepared = new ArrayList<>();
            for (MultipartFile file : files) {
                try {
                    prepared.add(media.prepareImage(file));
                } catch (InvalidMediaException e) {
                    String message = MediaService.BUSY.equals(e.getMessage()) || MediaService.QR_UNCHECKED.equals(
                            e.getMessage()) ? e.getMessage() : PHOTO_RULE;
                    throw ApiException.invalid(message, Map.of("photos", message));
                }
            }
            LocalDate day = today();
            tx.executeWithoutResult(status -> {
                guard.lockUserRow(userId);
                if (conversationId != null) {
                    checkConversation(userId, conversationId);
                }
                Usage usage = repository.lockUsage(userId, day);
                if (usage.documents() >= perDay) {
                    throw ApiException.tooManyRequests("Bạn đã nhờ đọc đủ " + perDay
                            + " giấy tờ hôm nay. Hẹn bạn ngày mai nhé.");
                }
                repository.addDocuments(userId, day, 1);
            });
            AskResult stored;
            try {
                Composed reading = read(prepared, day);
                String asked = "Ảnh giấy tờ (" + prepared.size() + " trang)";
                String title = reading.document() != null && !reading.document().docType().isBlank()
                        ? cut(reading.document().docType(), TITLE_MAX) : DOCUMENT_TITLE;
                stored = store(userId, conversationId, day, "DOCUMENT", asked, title, reading,
                        repository::addDocuments);
            } catch (RuntimeException e) {
                giveBack(userId, day, repository::addDocuments);
                throw e;
            }
            return withLimits(stored, userId);
        } finally {
            working.remove(userId);
        }
    }

    // ================================================================ the answer to a question

    /**
     * What was answered, before it is stored. {@code refund}: the question or letter is given back, because no
     * request went out to the model (BUSY before sending: no free slot, the pause after a failure; DISABLED). A failure
     * after a request was sent (BUSY of the service, ERROR such as an answer cut by its length or not the JSON asked
     * for, an unexpected exception) stays counted: a question that reliably makes the model fail must not cost its
     * Member nothing while it uses up the server's requests of the minute.
     */
    record Composed(String answerType, String text, boolean emergency, List<StoredCitation> citations,
                    List<String> followUps, List<RetrievalHit> retrieval, String model, int latencyMs,
                    Document document, boolean refund) {
    }

    /**
     * Earlier question/answer pairs (oldest first), what the question is searched together with when it leans on
     * what came before ({@link FollowUpSearch}: the latest question, or what the letter is about when it was read after
     * that question), and the latest reading of a letter in the conversation (null when none).
     */
    record History(List<String[]> pairs, String previousQuestion, Document letter) {
        static final History NONE = new History(List.of(), null, null);
    }

    /**
     * The answer to a question: small talk answered by the assistant itself ({@link SmallTalk}), as are questions
     * about what it can do ({@link AssistantLimits}); a question for a phone number from the "Khẩn cấp" list
     * ({@link ContactQuestions}); a question that does not say what it is about asked back ({@link AskedSubject}); the
     * others from the passages ({@link #passagesFor}, the greeting or call in front left out) and, when they are sure, or plausible and
     * the model is on, the model's answer from them. A question that found nothing: asked to say more when it holds no
     * word of a subject ("đi", "???"), else BUSY, not counted, while the knowledge base is not loaded yet
     * ({@link Retriever#STARTING}), else NOT_FOUND. In a conversation that holds the reading of a letter, the model
     * answers from that reading and the passages ({@link #aboutLetter}).
     */
    private Composed compose(String question, History history) {
        long started = System.nanoTime();
        boolean emergency = EmergencyDetector.detect(question);
        SmallTalk.Kind talk = emergency ? null : SmallTalk.detect(question);
        if (talk != null) {
            return own(SmallTalk.reply(talk, llm.aiEnabled() && documentsPerDay() > 0),
                    SmallTalk.offersQuestions(talk) ? suggestions(question) : List.of(), started);
        }
        // Read with its abbreviations written out; the model gets the question as typed and this reading
        String asked = SmallTalk.withoutCourtesy(question);
        String searched = ChatShorthand.expand(asked);
        ContactQuestions.Asked contact = contact(searched, history.previousQuestion());
        if (contact != null && contact.only()) {
            return contacts(contact, emergency, List.of(), started, false);
        }
        AssistantLimits.Kind limit = emergency ? null : AssistantLimits.detect(searched);
        if (limit != null) {
            return limits(limit, searched, started);
        }
        if (!emergency && history.previousQuestion() == null && AskedSubject.missing(searched)) {
            return askBack(searched, started);
        }
        List<String> parts = QuestionParts.of(searched);
        FollowUpSearch.Choice<RetrievalResult> choice = passagesFor(searched, history.previousQuestion(), parts);
        RetrievalResult found = choice.result();
        List<RetrievedChunk> passages = found.chunks() == null ? List.of() : found.chunks();
        List<RetrievalHit> hits = hits(passages);
        if (history.letter() != null && llm.aiEnabled()) {
            return aboutLetter(question, history, found, contact, emergency, hits, started);
        }
        boolean answerable = sure(found) || llm.aiEnabled() && plausible(found);
        if (contact != null && (!answerable || !llm.aiEnabled())) {
            return contacts(contact, emergency, hits, started, false);
        }
        if (!answerable) {
            if (!emergency && !KnowledgeText.hasContent(searched)) {
                return own(CLARIFY_TEXT, suggestions(question), started);
            }
            if (Retriever.STARTING.equals(found.mode())) {
                return failed("BUSY", emergency ? EMERGENCY_STARTING_TEXT : STARTING_TEXT, emergency, hits, started,
                        true);
            }
            return new Composed("NOT_FOUND", emergency ? EMERGENCY_NOT_FOUND_TEXT : NOT_FOUND_TEXT, emergency,
                    List.of(), List.of(), hits, null, elapsed(started), null, false);
        }
        if (!llm.aiEnabled()) {
            return quoted(QUOTED_INTRO, List.of(), passages, emergency, hits, started, false);
        }
        List<Turn> turns = new ArrayList<>();
        for (String[] pair : history.pairs()) {
            turns.add(Turn.user(Part.text(pair[0])));
            turns.add(Turn.model(pair[1]));
        }
        // The numbers of the "Khẩn cấp" list are one more passage of a question that also asks how to reach someone
        List<RetrievedChunk> given = new ArrayList<>(passages);
        if (contact != null) {
            given.add(ContactQuestions.passage(contact));
        }
        // "Vậy ở Tokyo thì sao?" is read as the previous question in Tokyo, the text that was searched
        String read = choice.joined() && AskedSubject.onlyPlace(searched) && !choice.query().contains("\n")
                ? choice.query() : searched.equals(asked) ? null : searched;
        turns.add(Turn.user(Part.text(AssistantPrompts.chatTurn(given, question, read,
                QuestionParts.compared(searched) ? List.of() : parts))));
        LlmAnswer reply;
        try {
            reply = llm.generate(new LlmRequest(AssistantPrompts.CHAT_USAGE, AssistantPrompts.CHAT_RULES, turns,
                    chatSchema, AssistantPrompts.CHAT_TEMPERATURE, AssistantPrompts.CHAT_MAX_TOKENS,
                    AssistantPrompts.CHAT_WITHIN));
        } catch (LlmException e) {
            boolean notSent = !LlmRequestException.wasSent(e);
            // Passages the search is sure of are quoted rather than nothing; close ones never without the model
            boolean quotable = sure(found);
            return switch (e.kind()) {
                case DISABLED -> quotable ? quoted(QUOTED_INTRO, List.of(), passages, emergency, hits, started, false)
                        : new Composed("NOT_FOUND", emergency ? EMERGENCY_NOT_FOUND_TEXT : NOT_FOUND_TEXT, emergency,
                                List.of(), List.of(), hits, null, elapsed(started), null, false);
                case BUSY -> contact != null ? contacts(contact, emergency, hits, started, notSent)
                        : quotable ? quoted(BUSY_QUOTED_INTRO, List.of(question), passages, emergency, hits, started,
                                notSent)
                        : failed("BUSY", BUSY_TEXT, emergency, hits, started, notSent);
                case BLOCKED -> failed("REFUSED", REFUSED_TEXT, emergency, hits, started, false);
                case ERROR -> failed("ERROR", ERROR_TEXT, emergency, hits, started, notSent);
            };
        } catch (RuntimeException e) {
            log.warn("Trợ lý Senpai: the model call failed: {}", e.toString());
            return failed("ERROR", ERROR_TEXT, emergency, hits, started, false);
        }
        String model = reply.model() == null || reply.model().isBlank() ? llm.model() : reply.model();
        JsonNode node = object(reply.text());
        if (node == null) {
            log.warn("Trợ lý Senpai: unreadable answer of {} characters", reply.text() == null ? 0 : reply.text().length());
            return new Composed("ERROR", ERROR_TEXT, emergency, List.of(), List.of(), hits, model, elapsed(started),
                    null, false);
        }
        emergency = emergency || node.path("emergency").asBoolean(false);
        String answer = node.path("answer").isTextual() ? node.path("answer").asText() : "";
        Cited cited = node.path("found").asBoolean(false)
                ? cite(AnswerConditions.complete(answer, given), given) : Cited.NONE;
        if (cited.citations().isEmpty()) {
            return new Composed("NOT_FOUND", emergency ? EMERGENCY_NOT_FOUND_TEXT : NOT_FOUND_TEXT, emergency,
                    List.of(), List.of(), hits, model, elapsed(started), null, false);
        }
        return new Composed("ANSWERED", cited.text(), emergency, cited.citations(), followUps(node.path("followUps")),
                hits, model, elapsed(started), null, false);
    }

    /**
     * A question in a conversation that holds the reading of a letter: always asked of the model, with that reading as
     * passage [1] ({@link AssistantPrompts#letterPassage}, rules {@link AssistantPrompts#LETTER_RULES}) and the
     * knowledge base's passages after it when the search is sure of them or they come close. "Đầy đủ ra" or "Dịch hết
     * ra" right after a reading is about the letter, which the knowledge base cannot answer (c=177, 17/12/2026). An
     * answer may then copy the letter's whole translation and text ({@value #LETTER_ANSWER_MAX} characters). Nothing
     * found: {@link #LETTER_NOT_FOUND_TEXT}. Such answers never reach the Moderators' list of gaps
     * ({@code ModeratorKnowledgeRepository}: no answer of a conversation after a reading).
     */
    private Composed aboutLetter(String question, History history, RetrievalResult found,
                                 ContactQuestions.Asked contact, boolean emergency, List<RetrievalHit> hits,
                                 long started) {
        List<RetrievedChunk> knowledge = found.chunks() == null ? List.of() : found.chunks();
        List<RetrievedChunk> passages = new ArrayList<>();
        passages.add(AssistantPrompts.letterPassage(history.letter()));
        if (sure(found) || plausible(found)) {
            passages.addAll(knowledge);
        }
        if (contact != null) {
            passages.add(ContactQuestions.passage(contact));
        }
        List<Turn> turns = new ArrayList<>();
        for (String[] pair : history.pairs()) {
            turns.add(Turn.user(Part.text(pair[0])));
            turns.add(Turn.model(pair[1]));
        }
        turns.add(Turn.user(Part.text(AssistantPrompts.chatTurn(passages, question))));
        String notFound = emergency ? EMERGENCY_NOT_FOUND_TEXT : LETTER_NOT_FOUND_TEXT;
        LlmAnswer reply;
        try {
            reply = llm.generate(new LlmRequest(AssistantPrompts.CHAT_USAGE, AssistantPrompts.LETTER_RULES, turns,
                    chatSchema, AssistantPrompts.CHAT_TEMPERATURE, AssistantPrompts.LETTER_MAX_TOKENS));
        } catch (LlmException e) {
            boolean notSent = !LlmRequestException.wasSent(e);
            return switch (e.kind()) {
                // Only the knowledge base's passages are ever quoted, never the letter
                case BUSY -> sure(found)
                        ? quoted(BUSY_QUOTED_INTRO, List.of(question), knowledge, emergency, hits, started, notSent)
                        : failed("BUSY", BUSY_TEXT, emergency, hits, started, notSent);
                case BLOCKED -> failed("REFUSED", REFUSED_TEXT, emergency, hits, started, false);
                case DISABLED -> new Composed("NOT_FOUND", notFound, emergency, List.of(), List.of(), hits, null,
                        elapsed(started), null, notSent);
                case ERROR -> failed("ERROR", ERROR_TEXT, emergency, hits, started, notSent);
            };
        } catch (RuntimeException e) {
            log.warn("Trợ lý Senpai: the model call about a letter failed: {}", e.toString());
            return failed("ERROR", ERROR_TEXT, emergency, hits, started, false);
        }
        String model = reply.model() == null || reply.model().isBlank() ? llm.model() : reply.model();
        JsonNode node = object(reply.text());
        if (node == null) {
            log.warn("Trợ lý Senpai: unreadable answer about a letter, {} characters",
                    reply.text() == null ? 0 : reply.text().length());
            return new Composed("ERROR", ERROR_TEXT, emergency, List.of(), List.of(), hits, model, elapsed(started),
                    null, false);
        }
        emergency = emergency || node.path("emergency").asBoolean(false);
        String answer = node.path("answer").isTextual() ? node.path("answer").asText() : "";
        Cited cited = node.path("found").asBoolean(false) ? cite(answer, passages, LETTER_ANSWER_MAX) : Cited.NONE;
        if (cited.citations().isEmpty()) {
            return new Composed("NOT_FOUND", emergency ? EMERGENCY_NOT_FOUND_TEXT : LETTER_NOT_FOUND_TEXT, emergency,
                    List.of(), List.of(), hits, model, elapsed(started), null, false);
        }
        return new Composed("ANSWERED", cited.text(), emergency, cited.citations(), followUps(node.path("followUps")),
                hits, model, elapsed(started), null, false);
    }

    /**
     * The passages for a question, searched as {@link FollowUpSearch} says: a question referring back by its words
     * ("Thế có mất phí không?") together with the previous question first, unless the question alone keeps to a
     * subject of its own; any other question alone first, a short one joined only when alone finds nothing sure.
     * <p>
     * A text without a word of a subject ({@link KnowledgeText#hasContent}: "Đầy đủ ra", "ở đâu?") is never sure or
     * close on its own: its passages come near only by meaning, and a vague request comes near the introduction of any
     * guide (c=177, 17/12/2026: "Đầy đủ ra" was answered from the bank and utilities guides). Joined with the previous
     * question it is searched as before; alone and with nothing before it, the member is asked to say more.
     * <p>
     * A question of its own about several things ({@code parts}) is searched whole and once for each of them
     * ({@link #withParts}).
     */
    private FollowUpSearch.Choice<RetrievalResult> passagesFor(String question, String previousQuestion,
                                                               List<String> parts) {
        List<KnowledgeText.Term> asked = KnowledgeText.terms(question);
        String previous = previousQuestion == null ? null
                : ChatShorthand.expand(SmallTalk.withoutCourtesy(previousQuestion));
        FollowUpSearch.Choice<RetrievalResult> choice = FollowUpSearch.search(question, previous, this::search,
                r -> found(r, asked));
        return choice.joined() || parts.isEmpty() ? choice
                : new FollowUpSearch.Choice<>(choice.query(), withParts(choice.result(), parts), false);
    }

    /**
     * The passages of the whole question and of each of its parts, at most {@value #PARTS_TOP_K}: first the best one of
     * the whole question, then the best one of each part (so two of them quoted are about two things), then the others
     * of the whole question, then up to {@value #PART_PASSAGES} of each part. Sure when one of these searches is: the
     * model says which part it found nothing about. A part that finds nothing sure or close adds nothing.
     */
    private RetrievalResult withParts(RetrievalResult whole, List<String> parts) {
        List<RetrievalResult> found = parts.stream().map(this::search).filter(r -> sure(r) || plausible(r)).toList();
        if (found.isEmpty()) {
            return whole;
        }
        Map<Long, RetrievedChunk> merged = new LinkedHashMap<>();
        List<RetrievedChunk> together = sure(whole) || plausible(whole) ? whole.chunks() : List.of();
        together.stream().limit(1).forEach(chunk -> merged.putIfAbsent(chunk.chunkId(), chunk));
        found.forEach(r -> merged.putIfAbsent(r.chunks().get(0).chunkId(), r.chunks().get(0)));
        together.forEach(chunk -> merged.putIfAbsent(chunk.chunkId(), chunk));
        found.forEach(r -> r.chunks().stream().limit(PART_PASSAGES)
                .forEach(chunk -> merged.putIfAbsent(chunk.chunkId(), chunk)));
        boolean sure = sure(whole) || found.stream().anyMatch(AssistantService::sure);
        return new RetrievalResult(merged.values().stream().limit(PARTS_TOP_K).toList(), sure, true, whole.mode(),
                whole.latencyMs() + found.stream().mapToLong(RetrievalResult::latencyMs).sum());
    }

    /** One search of the question's passages; a text without a word of a subject is never sure or close. */
    private RetrievalResult search(String text) {
        RetrievalResult result = retrieve(text, TOP_K);
        if (KnowledgeText.hasContent(text) || !result.plausible()) {
            return result;
        }
        return new RetrievalResult(result.chunks(), false, false, result.mode(), result.latencyMs());
    }

    /**
     * A retrieval as {@link FollowUpSearch} reads it: sure, the document of each passage, and whether the passages
     * hold a word of a subject of the question asked ({@code asked}).
     */
    private static FollowUpSearch.Found found(RetrievalResult result, List<KnowledgeText.Term> asked) {
        List<RetrievedChunk> chunks = result.chunks() == null ? List.of() : result.chunks();
        StringBuilder text = new StringBuilder();
        for (RetrievedChunk chunk : chunks) {
            text.append(chunk.title() == null ? "" : chunk.title()).append('\n')
                    .append(chunk.heading() == null ? "" : chunk.heading()).append('\n')
                    .append(chunk.content() == null ? "" : chunk.content()).append('\n');
        }
        return new FollowUpSearch.Found(sure(result), chunks.stream().map(AssistantService::document).toList(),
                KnowledgeText.holdsAnyContent(asked, text.toString()));
    }

    private static String document(RetrievedChunk chunk) {
        return chunk.sourceId() == null ? "D" + chunk.documentId() : chunk.sourceType() + ":" + chunk.sourceId();
    }

    private static boolean sure(RetrievalResult result) {
        return result.confident() && result.chunks() != null && !result.chunks().isEmpty();
    }

    /** Close enough to ask the model, which may still find no answer (never quoted without it). */
    private static boolean plausible(RetrievalResult result) {
        return result.plausible() && result.chunks() != null && !result.chunks().isEmpty();
    }

    /**
     * Small talk the assistant answers itself, or null: never a message about an emergency ("giúp tôi với, có cháy"
     * is searched, and shows the emergency card).
     */
    static SmallTalk.Kind smallTalk(String question) {
        return EmergencyDetector.detect(question) ? null : SmallTalk.detect(question);
    }

    /** {@value #FOLLOW_UPS_MAX} of the example questions, a different set for different messages. */
    static List<String> suggestions(String question) {
        int start = Math.floorMod(question == null ? 0 : question.hashCode(), SUGGESTIONS.size());
        List<String> picked = new ArrayList<>();
        for (int i = 0; i < FOLLOW_UPS_MAX && i < SUGGESTIONS.size(); i++) {
            picked.add(SUGGESTIONS.get((start + i) % SUGGESTIONS.size()));
        }
        return List.copyOf(picked);
    }

    /**
     * An answer the assistant writes itself, without the knowledge base or the model: ANSWERED without sources (the
     * page shows no 👍/👎 and no disclaimer under it, and later questions do not lean on it), nothing to give back.
     */
    private Composed own(String text, List<String> followUps, long started) {
        return new Composed("ANSWERED", text, false, List.of(), followUps, List.of(), OWN_MODEL, elapsed(started),
                null, false);
    }

    /** A question that names only an aspect, asked back: which card, or which matter ({@link AskedSubject}). */
    private Composed askBack(String question, long started) {
        return AskedSubject.card(question) ? own(WHICH_CARD_TEXT, WHICH_CARD_QUESTIONS, started)
                : own(WHICH_MATTER_TEXT, WHICH_MATTER_QUESTIONS, started);
    }

    /**
     * What the question asks of the "Khẩn cấp" list, or null. "Còn ở Osaka?" after a question for the embassy's
     * number asks for the number there.
     */
    private ContactQuestions.Asked contact(String question, String previousQuestion) {
        if (ContactQuestions.mayAsk(question)) {
            return ContactQuestions.ask(question, contactList());
        }
        if (previousQuestion != null && AskedSubject.onlyPlace(question)
                && ContactQuestions.mayAsk(previousQuestion)) {
            return ContactQuestions.ask(FollowUpSearch.joined(previousQuestion, question), contactList());
        }
        return null;
    }

    /** The "Khẩn cấp" list as everyone sees it; empty when it cannot be read (the question is then searched). */
    private PublicList contactList() {
        try {
            return emergencyContacts.publicList();
        } catch (RuntimeException e) {
            log.warn("Trợ lý Senpai: the emergency contacts could not be read: {}", e.toString());
            return new PublicList(List.of(), null);
        }
    }

    /** The numbers asked for, copied from the "Khẩn cấp" list with their official pages; no model. */
    private Composed contacts(ContactQuestions.Asked asked, boolean emergency, List<RetrievalHit> hits, long started,
                              boolean refund) {
        List<String> next = ContactQuestions.EMBASSY.equals(asked.group())
                ? List.of("Mất hộ chiếu Việt Nam thì phải làm gì?") : List.of();
        return new Composed("ANSWERED", ContactQuestions.text(asked), emergency, ContactQuestions.citations(asked),
                next, hits, OWN_MODEL, elapsed(started), null, refund);
    }

    /** What the assistant does not do or promise, with the immigration information line when the list has it. */
    private Composed limits(AssistantLimits.Kind kind, String question, long started) {
        Contact line = ContactQuestions.vietnameseLine(contactList(), IMMIGRATION_LINE);
        String text = AssistantLimits.text(kind, llm.aiEnabled() && documentsPerDay() > 0, line);
        List<StoredCitation> citations = line == null ? List.of() : List.of(ContactQuestions.citation(1, line));
        return new Composed("ANSWERED", text, false, citations, AssistantLimits.followUps(question), List.of(),
                OWN_MODEL, elapsed(started), null, false);
    }

    /**
     * Without the model: the top passages quoted, each with its marker, as "title › heading: excerpt" (the heading
     * left out when it is the title again, and an FAQ's question, which starts its content, not quoted twice).
     */
    /**
     * The top passages, quoted ({@code intro} first; model "none"): without the model, or while every model is busy
     * ({@code followUps} then offers the question again; {@code refund} when nothing went out).
     */
    private Composed quoted(String intro, List<String> followUps, List<RetrievedChunk> passages, boolean emergency,
                            List<RetrievalHit> hits, long started, boolean refund) {
        StringBuilder text = new StringBuilder(intro);
        List<StoredCitation> citations = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (RetrievedChunk passage : passages) {
            if (citations.size() == QUOTED_PASSAGES) {
                break;
            }
            if (!seen.add(key(passage))) {
                continue;
            }
            int n = citations.size() + 1;
            citations.add(citation(n, passage));
            text.append("\n- ").append(AssistantPrompts.label(passage)).append(": ")
                    .append(excerpt(AssistantPrompts.contentAfterTitle(passage))).append(" [").append(n).append(']');
        }
        return new Composed("ANSWERED", text.toString(), emergency, citations, followUps, hits, "none",
                elapsed(started), null, refund);
    }

    private Composed failed(String type, String text, boolean emergency, List<RetrievalHit> hits, long started,
                            boolean refund) {
        return new Composed(type, text, emergency, List.of(), List.of(), hits, llm.model(), elapsed(started), null,
                refund);
    }

    /** The answer's text with its markers checked and renumbered, and the sources they point at. */
    record Cited(String text, List<StoredCitation> citations) {
        static final Cited NONE = new Cited("", List.of());
    }

    /**
     * Markers outside 1..k are removed (with the space before them); the others are renumbered by first appearance,
     * passages of the same document and heading sharing one number. No marker left → no answer (NOT_FOUND).
     * Markdown the model may still write (bold, headings, "* " bullets) becomes plain text; the text is cut to
     * {@value #ANSWER_MAX} characters.
     */
    static Cited cite(String answer, List<RetrievedChunk> passages) {
        return cite(answer, passages, ANSWER_MAX);
    }

    /** As {@link #cite(String, List)}, the text cut to {@code max} characters (an answer about a letter: more). */
    static Cited cite(String answer, List<RetrievedChunk> passages, int max) {
        if (answer == null || answer.isBlank() || passages.isEmpty()) {
            return Cited.NONE;
        }
        String text = answer.replace("\r\n", "\n").replace('\r', '\n');
        text = MARKER_LIST.matcher(text).replaceAll(m -> {
            StringBuilder markers = new StringBuilder();
            for (String n : m.group(1).split("\\s*[,;，、]\\s*")) {
                markers.append('[').append(n.strip()).append(']');
            }
            return Matcher.quoteReplacement(markers.toString());
        });
        text = WIDE_MARKER.matcher(text).replaceAll("[$1]");
        text = EMPHASIS.matcher(text).replaceAll("");
        text = HEADING.matcher(text).replaceAll("");
        text = BULLET.matcher(text).replaceAll("- ");
        text = INLINE_BULLET.matcher(text).replaceAll("\n- ");
        text = cutText(text.strip(), max);

        Map<String, Integer> numberOfKey = new LinkedHashMap<>();
        Map<Integer, Integer> numberOfPassage = new HashMap<>();
        List<StoredCitation> citations = new ArrayList<>();
        Matcher marker = MARKER.matcher(text);
        StringBuilder out = new StringBuilder();
        while (marker.find()) {
            String leading = marker.group().substring(0, marker.group().indexOf('['));
            int n = Integer.parseInt(marker.group(1));
            if (n < 1 || n > passages.size()) {
                marker.appendReplacement(out, "");
                continue;
            }
            Integer number = numberOfPassage.get(n);
            if (number == null) {
                RetrievedChunk passage = passages.get(n - 1);
                number = numberOfKey.get(key(passage));
                if (number == null) {
                    number = citations.size() + 1;
                    numberOfKey.put(key(passage), number);
                    citations.add(citation(number, passage));
                }
                numberOfPassage.put(n, number);
            }
            marker.appendReplacement(out, Matcher.quoteReplacement(leading + "[" + number + "]"));
        }
        marker.appendTail(out);
        if (citations.isEmpty()) {
            return Cited.NONE;
        }
        String tidy = REPEATED_MARKER.matcher(out.toString()).replaceAll("$1");
        tidy = TRAILING_SPACES.matcher(tidy).replaceAll("");
        tidy = BLANK_LINES.matcher(tidy).replaceAll("\n\n").strip();
        return new Cited(tidy, List.copyOf(citations));
    }

    private static List<String> followUps(JsonNode node) {
        if (!node.isArray()) {
            return List.of();
        }
        Set<String> result = new LinkedHashSet<>();
        for (JsonNode item : node) {
            if (result.size() == FOLLOW_UPS_MAX) {
                break;
            }
            if (!item.isTextual()) {
                continue;
            }
            String text = SPACES.matcher(ANY_MARKER.matcher(item.asText()).replaceAll("")).replaceAll(" ").strip();
            if (!text.isEmpty()) {
                result.add(cut(text, FOLLOW_UP_MAX));
            }
        }
        return List.copyOf(result);
    }

    // ================================================================ reading a letter

    /**
     * One request with the photos; when its answer is cut by its length (a dense letter), one more asking for no
     * original text and a shorter translation ({@link AssistantPrompts.DocumentAsk#BRIEF}). When the first answer
     * shortened a short translation or original text ({@link AssistantPrompts#shortenedTooEarly}: c=177, a New Year
     * card of two lines read as one line and "... (đã rút gọn)"), one more asking for both in full
     * ({@link AssistantPrompts.DocumentAsk#FULL}), kept when it is a reading of a document; otherwise the first stays.
     * The letter is given back only when no request went out.
     */
    private Composed read(List<Prepared> photos, LocalDate today) {
        long started = System.nanoTime();
        boolean sent = false;
        LlmAnswer reply = null;
        AssistantPrompts.DocumentAsk ask = AssistantPrompts.DocumentAsk.FIRST;
        while (reply == null) {
            try {
                reply = llm.generate(documentRequest(photos, today, ask));
            } catch (LlmException e) {
                sent |= LlmRequestException.wasSent(e);
                if (ask == AssistantPrompts.DocumentAsk.FIRST && LlmRequestException.wasTruncated(e)) {
                    log.info("Trợ lý Senpai: a letter's reading was cut by its length, asked again without the"
                            + " original text");
                    ask = AssistantPrompts.DocumentAsk.BRIEF;
                    continue;
                }
                boolean notSent = !sent;
                return switch (e.kind()) {
                    case BUSY -> failed("BUSY", BUSY_TEXT, false, List.of(), started, notSent);
                    case BLOCKED -> failed("REFUSED", DOCUMENT_BLOCKED_TEXT, false, List.of(), started, false);
                    case DISABLED, ERROR -> failed("ERROR", ERROR_TEXT, false, List.of(), started, notSent);
                };
            } catch (RuntimeException e) {
                log.warn("Trợ lý Senpai: reading a letter failed: {}", e.toString());
                return failed("ERROR", ERROR_TEXT, false, List.of(), started, false);
            }
        }
        String model = reply.model() == null || reply.model().isBlank() ? llm.model() : reply.model();
        JsonNode node = object(reply.text());
        if (ask == AssistantPrompts.DocumentAsk.FIRST && node != null && shortenedTooEarly(node)
                && photoVerdict(node, photos.size()) == PhotoVerdict.DOCUMENT) {
            log.info("Trợ lý Senpai: a letter's reading shortened a short text, asked again in full");
            LlmAnswer full = readInFull(photos, today);
            JsonNode fullNode = full == null ? null : object(full.text());
            if (fullNode != null && photoVerdict(fullNode, photos.size()) == PhotoVerdict.DOCUMENT
                    && !unread(document(fullNode))) {
                node = fullNode;
                model = full.model() == null || full.model().isBlank() ? model : full.model();
            }
        }
        if (node == null) {
            log.warn("Trợ lý Senpai: unreadable reading of {} characters", reply.text() == null ? 0 : reply.text().length());
            return new Composed("ERROR", ERROR_TEXT, false, List.of(), List.of(), List.of(), model, elapsed(started),
                    null, false);
        }
        switch (photoVerdict(node, photos.size())) {
            case UNSORTED -> {
                log.warn("Trợ lý Senpai: a reading did not sort each of its {} photos", photos.size());
                return new Composed("ERROR", ERROR_TEXT, false, List.of(), List.of(), List.of(), model,
                        elapsed(started), null, false);
            }
            case IDENTITY_CARD -> {
                return new Composed("REFUSED", ID_CARD_TEXT, false, List.of(), List.of(), List.of(), model,
                        elapsed(started), null, false);
            }
            case NOT_DOCUMENT -> {
                return new Composed("REFUSED", NOT_DOCUMENT_TEXT, false, List.of(), List.of(), List.of(), model,
                        elapsed(started), null, false);
            }
            case DOCUMENT -> {
                // read below
            }
        }
        Document document = document(node);
        if (unread(document)) {
            log.warn("Trợ lý Senpai: a reading sorted its photos as a document but read nothing from them");
            return new Composed("ERROR", DOCUMENT_UNREAD_TEXT, false, List.of(), List.of(), List.of(), model,
                    elapsed(started), null, false);
        }
        List<StoredCitation> related = List.of();
        List<RetrievalHit> hits = List.of();
        String about = (document.docType() + " " + document.summary()).strip();
        if (!about.isEmpty()) {
            RetrievalResult found = retrieve(cut(about, QUESTION_MAX), RELATED_K);
            List<RetrievedChunk> passages = found.chunks() == null ? List.of() : found.chunks();
            hits = hits(passages);
            if (found.confident()) {
                related = distinct(passages);
            }
        }
        String text = document.summary().isBlank() ? DOCUMENT_EMPTY_SUMMARY : document.summary();
        return new Composed("ANSWERED", text, false, related, List.of(), hits, model, elapsed(started), document,
                false);
    }

    /** What the photos of a letter show, from the model's {@code photos} entries (rule 1 of the document rules). */
    enum PhotoVerdict {
        /** At least one photo is a document and none an identity card: the reading is kept. */
        DOCUMENT,
        /** One photo (any) is an identity card: nothing of the reading is kept. */
        IDENTITY_CARD,
        /** No photo is a document. */
        NOT_DOCUMENT,
        /** Fewer entries than photos, or none: a photo may not have been looked at, so nothing is kept. */
        UNSORTED
    }

    /**
     * The verdict on a reading of {@code photoCount} photos: every photo must have its entry in {@code photos} (an
     * answer that sorted fewer may have missed the residence card sent with a letter), one IDENTITY_CARD refuses the
     * whole reading, and at least one DOCUMENT is needed to keep it. Unknown kinds count as OTHER.
     */
    static PhotoVerdict photoVerdict(JsonNode reading, int photoCount) {
        JsonNode photos = reading == null ? null : reading.path("photos");
        if (photos == null || !photos.isArray() || photos.isEmpty() || photos.size() < photoCount) {
            return PhotoVerdict.UNSORTED;
        }
        boolean document = false;
        for (JsonNode photo : photos) {
            String kind = photo.path("kind").asText("").strip().toUpperCase(Locale.ROOT);
            if (AssistantPrompts.PHOTO_ID_KINDS.contains(kind)) {
                return PhotoVerdict.IDENTITY_CARD;
            }
            document |= AssistantPrompts.PHOTO_FORM.equals(kind) || AssistantPrompts.PHOTO_LETTER.equals(kind);
        }
        return document ? PhotoVerdict.DOCUMENT : PhotoVerdict.NOT_DOCUMENT;
    }

    /** True when the reading's translation or original text was shortened though it is short. */
    static boolean shortenedTooEarly(JsonNode reading) {
        return AssistantPrompts.shortenedTooEarly(reading.path("translation").asText(""))
                || AssistantPrompts.shortenedTooEarly(reading.path("originalText").asText(""));
    }

    /**
     * The photos asked once more with everything in full; null when that request fails (the first reading is kept,
     * so a failure here never takes away an answer the member already has).
     */
    private LlmAnswer readInFull(List<Prepared> photos, LocalDate today) {
        try {
            return llm.generate(documentRequest(photos, today, AssistantPrompts.DocumentAsk.FULL));
        } catch (LlmException e) {
            log.info("Trợ lý Senpai: reading a letter in full failed ({}), the first reading is kept", e.kind());
            return null;
        } catch (RuntimeException e) {
            log.warn("Trợ lý Senpai: reading a letter in full failed: {}", e.toString());
            return null;
        }
    }

    private LlmRequest documentRequest(List<Prepared> photos, LocalDate today, AssistantPrompts.DocumentAsk ask) {
        List<Part> parts = new ArrayList<>();
        for (Prepared photo : photos) {
            parts.add(Part.image(photo.bytes(), photo.mimeType()));
        }
        parts.add(Part.text(AssistantPrompts.documentTurn(photos.size(), today, ask)));
        return new LlmRequest(AssistantPrompts.DOCUMENT_USAGE, AssistantPrompts.DOCUMENT_RULES,
                List.of(new Turn("user", List.copyOf(parts))), documentSchema, AssistantPrompts.DOCUMENT_TEMPERATURE,
                AssistantPrompts.DOCUMENT_MAX_TOKENS);
    }

    /**
     * True when a reading kept as a document holds nothing to show: no summary, translation or original text (the
     * model sorted a photo as a form or letter, then left every field empty as for an identity card).
     */
    static boolean unread(Document document) {
        return document.summary().isBlank() && document.translation().isBlank() && document.originalText().isBlank();
    }

    /** The reading as stored and shown: fields cleaned, cut and masked ({@link PersonalNumbers}); no sources yet. */
    private static Document document(JsonNode node) {
        List<Deadline> deadlines = new ArrayList<>();
        for (JsonNode item : node.path("deadlines")) {
            if (deadlines.size() == DOC_LIST) {
                break;
            }
            String date = field(item, "date", DOC_ITEM);
            String what = field(item, "what", DOC_ITEM);
            if (!date.isEmpty() || !what.isEmpty()) {
                deadlines.add(new Deadline(date, what));
            }
        }
        List<Amount> amounts = new ArrayList<>();
        for (JsonNode item : node.path("amounts")) {
            if (amounts.size() == DOC_LIST) {
                break;
            }
            String amount = field(item, "amount", DOC_ITEM);
            String what = field(item, "what", DOC_ITEM);
            if (!amount.isEmpty() || !what.isEmpty()) {
                amounts.add(new Amount(amount, what));
            }
        }
        List<String> actions = new ArrayList<>();
        for (JsonNode item : node.path("actions")) {
            if (actions.size() == DOC_ACTIONS) {
                break;
            }
            String action = item.isTextual() ? clean(item.asText(), DOC_ITEM, false) : "";
            if (!action.isEmpty()) {
                actions.add(action);
            }
        }
        String urgency = node.path("urgency").asText("").strip().toUpperCase(Locale.ROOT);
        return new Document(field(node, "docType", DOC_SHORT), field(node, "sender", DOC_SHORT),
                clean(node.path("summary").asText(""), DOC_SUMMARY, true), List.copyOf(deadlines),
                List.copyOf(amounts), List.copyOf(actions),
                clean(node.path("translation").asText(""), DOC_TRANSLATION, true),
                clean(node.path("originalText").asText(""), DOC_ORIGINAL, true),
                URGENCIES.contains(urgency) ? urgency : "LOW", null);
    }

    private static String field(JsonNode node, String name, int max) {
        JsonNode value = node.path(name);
        return value.isTextual() || value.isNumber() ? clean(value.asText(), max, false) : "";
    }

    /** Masked, stripped and cut; {@code lines} keeps line breaks (translation, original text), else one line. */
    private static String clean(String text, int max, boolean lines) {
        if (text == null) {
            return "";
        }
        String value = INVISIBLE.matcher(text).replaceAll("");
        value = lines ? TRAILING_SPACES.matcher(value.replace("\r\n", "\n").replace('\r', '\n')).replaceAll("")
                : SPACES.matcher(value).replaceAll(" ");
        value = BLANK_LINES.matcher(value).replaceAll("\n\n");
        return cutText(PersonalNumbers.mask(value.strip()), max);
    }

    // ================================================================ storing

    /** Adds {@code delta} to the counter a question or letter was counted on. */
    @FunctionalInterface
    private interface Counter {
        void add(long userId, LocalDate day, int delta);
    }

    /**
     * Stores the Member's message and the answer in the conversation (a new one when {@code conversationId} is null)
     * and gives the count back when no request went out to the model ({@link Composed#refund}), in the same
     * transaction. A conversation deleted meanwhile → 404; then, as for any failure here, the caller gives the count
     * back ({@link #giveBack}). The result has no limits yet ({@link #withLimits}).
     */
    private AskResult store(long userId, Long conversationId, LocalDate day, String kind, String asked, String title,
                            Composed answer, Counter counter) {
        Instant now = now();
        String citations = write(answer.citations());
        String retrieval = write(answer.retrieval());
        String content = answer.document() != null ? write(answer.document()) : answer.text();
        AskResult result = tx.execute(status -> {
            guard.lockUserRow(userId);
            long id;
            String conversationTitle;
            if (conversationId == null) {
                id = repository.createConversation(userId, title, now);
                conversationTitle = title;
            } else {
                ConversationRow row = repository.lockConversation(conversationId)
                        .filter(c -> c.userId() == userId).orElse(null);
                if (row == null) {
                    return null;
                }
                id = row.id();
                conversationTitle = row.title();
            }
            long questionId = repository.insertMessage(new NewMessage(id, "USER", kind, null, asked, null, false,
                    null, null, null, null, now));
            long answerId = repository.insertMessage(new NewMessage(id, "ASSISTANT", kind, questionId, content,
                    answer.answerType(), answer.emergency(), citations, retrieval, answer.model(), answer.latencyMs(),
                    now));
            repository.touchConversation(id, now);
            if (answer.refund()) {
                counter.add(userId, day, -1);
            }
            List<Citation> shown = answer.citations().stream().map(StoredCitation::view).toList();
            Message question = new Message(questionId, "USER", kind, asked, null, false, List.of(), List.of(), null,
                    null, now);
            Message reply = "DOCUMENT".equals(kind)
                    ? new Message(answerId, "ASSISTANT", kind, answer.text(), answer.answerType(), false, List.of(),
                    List.of(), withRelated(answer.document(), shown), null, now)
                    : new Message(answerId, "ASSISTANT", kind, answer.text(), answer.answerType(), answer.emergency(),
                    shown, answer.followUps(), null, null, now);
            return new AskResult(id, conversationTitle, question, reply, null);
        });
        if (result == null) {
            throw notFound(CONVERSATION_NOT_FOUND);
        }
        return result;
    }

    private AskResult withLimits(AskResult result, long userId) {
        return new AskResult(result.conversationId(), result.title(), result.question(), result.answer(),
                limits(userId));
    }

    /**
     * Gives a counted question or letter back after a failure that stored nothing (the conversation deleted meanwhile,
     * the account locked meanwhile, a database error). A failure here is only logged: the error the Member sees is the
     * first one.
     */
    private void giveBack(long userId, LocalDate day, Counter counter) {
        try {
            tx.executeWithoutResult(status -> counter.add(userId, day, -1));
        } catch (RuntimeException e) {
            log.warn("Trợ lý Senpai: could not give a count back to member {}: {}", userId, e.toString());
        }
    }

    /** The conversation, the Member's own, with room for two more messages; its last question/answer pairs. */
    private ConversationRow checkConversation(long userId, long conversationId) {
        ConversationRow row = repository.conversation(conversationId).filter(c -> c.userId() == userId)
                .orElseThrow(() -> notFound(CONVERSATION_NOT_FOUND));
        if (repository.messageCount(row.id()) + 2 > CONVERSATION_MAX_MESSAGES) {
            throw ApiException.conflict(CONVERSATION_FULL);
        }
        return row;
    }

    /**
     * The last {@value #HISTORY_PAIRS} text questions with an answer from the knowledge base or the letter (ANSWERED
     * or NOT_FOUND), markers removed from the answers, the latest text question whatever its answer, and the latest
     * reading of a letter in the conversation. When that reading came after the latest text question (or there is
     * none), a question leaning on what came before is searched together with what the letter is about (its type and
     * summary) instead.
     */
    private History history(ConversationRow conversation) {
        List<MessageRow> latest = repository.latestMessages(conversation.id(), 4 * HISTORY_PAIRS + 4);
        MessageRow reading = repository.latestReading(conversation.id()).orElse(null);
        Document letter = reading == null ? null : parseDocument(reading.content());
        // Questions the assistant answered itself (small talk, asked to say more): nothing to lean on
        Set<Long> own = new HashSet<>();
        for (MessageRow row : latest) {
            if ("ASSISTANT".equals(row.role()) && row.questionId() != null && ownAnswer(row)) {
                own.add(row.questionId());
            }
        }
        Map<Long, MessageRow> questions = new HashMap<>();
        String previous = null;
        long previousId = 0;
        for (MessageRow row : latest) {
            if ("USER".equals(row.role()) && "TEXT".equals(row.kind()) && !own.contains(row.id())) {
                questions.put(row.id(), row);
                if (previous == null) {
                    previous = row.content();
                    previousId = row.id();
                }
            }
        }
        if (letter != null && reading.id() > previousId) {
            String about = SPACES.matcher(nullToEmpty(letter.docType()) + " " + nullToEmpty(letter.summary()))
                    .replaceAll(" ").strip();
            previous = about.isEmpty() ? null : cut(about, QUESTION_MAX);
        }
        List<String[]> pairs = new ArrayList<>();
        for (MessageRow row : latest) {
            if (pairs.size() == HISTORY_PAIRS) {
                break;
            }
            boolean usable = "ASSISTANT".equals(row.role()) && "TEXT".equals(row.kind())
                    && ("ANSWERED".equals(row.answerType()) || "NOT_FOUND".equals(row.answerType()));
            MessageRow asked = usable && row.questionId() != null ? questions.get(row.questionId()) : null;
            if (asked != null) {
                String answer = SPACES.matcher(ANY_MARKER.matcher(row.content()).replaceAll(""))
                        .replaceAll(" ").strip();
                pairs.add(new String[]{asked.content(), answer});
            }
        }
        Collections.reverse(pairs);
        return new History(List.copyOf(pairs), previous, letter);
    }

    private static String nullToEmpty(String text) {
        return text == null ? "" : text;
    }

    /** An answer without sources: written by the assistant itself (an answer from the knowledge base cites one). */
    private boolean ownAnswer(MessageRow row) {
        return "TEXT".equals(row.kind()) && "ANSWERED".equals(row.answerType())
                && parseCitations(row.citations()).isEmpty();
    }

    // ================================================================ views

    private Message view(MessageRow row) {
        List<Citation> citations = parseCitations(row.citations()).stream().map(StoredCitation::view).toList();
        if ("DOCUMENT".equals(row.kind()) && "ASSISTANT".equals(row.role()) && "ANSWERED".equals(row.answerType())) {
            Document document = parseDocument(row.content());
            if (document != null) {
                String text = document.summary() == null || document.summary().isBlank() ? DOCUMENT_EMPTY_SUMMARY
                        : document.summary();
                return new Message(row.id(), row.role(), row.kind(), text, row.answerType(), row.emergency(),
                        List.of(), List.of(), withRelated(document, citations), row.feedback(), row.createdAt());
            }
        }
        return new Message(row.id(), row.role(), row.kind(), row.content(), row.answerType(), row.emergency(),
                "DOCUMENT".equals(row.kind()) ? List.of() : citations, List.of(), null, row.feedback(),
                row.createdAt());
    }

    private static Document withRelated(Document document, List<Citation> related) {
        if (document == null) {
            return null;
        }
        return new Document(document.docType(), document.sender(), document.summary(), nonNull(document.deadlines()),
                nonNull(document.amounts()), nonNull(document.actions()), document.translation(),
                document.originalText(), document.urgency(), related);
    }

    private static <T> List<T> nonNull(List<T> list) {
        return list == null ? List.of() : list;
    }

    private List<StoredCitation> parseCitations(String citations) {
        if (citations == null || citations.isBlank()) {
            return List.of();
        }
        try {
            List<StoredCitation> list = json.readValue(citations, CITATIONS);
            return list == null ? List.of() : list;
        } catch (JsonProcessingException e) {
            return List.of();
        }
    }

    private Document parseDocument(String content) {
        try {
            return json.readValue(content, Document.class);
        } catch (JsonProcessingException | IllegalArgumentException e) {
            return null;
        }
    }

    // ================================================================ helpers

    public Limits limits(long userId) {
        Usage usage = repository.usage(userId, today());
        int questions = questionsPerDay();
        int documents = documentsPerDay();
        return new Limits(questions, Math.max(0, questions - usage.questions()), documents,
                Math.max(0, documents - usage.documents()));
    }

    private int questionsPerDay() {
        return Math.max(0, settings.getInt(QUESTIONS_PER_DAY, QUESTIONS_PER_DAY_DEFAULT));
    }

    private int documentsPerDay() {
        return Math.max(0, settings.getInt(DOCUMENTS_PER_DAY, DOCUMENTS_PER_DAY_DEFAULT));
    }

    int keepDays() {
        return Math.max(1, Math.min(365, settings.getInt(KEEP_DAYS, KEEP_DAYS_DEFAULT)));
    }

    private void enter(long userId) {
        if (!working.add(userId)) {
            throw ApiException.tooManyRequests(ONE_AT_A_TIME);
        }
    }

    private RetrievalResult retrieve(String query, int topK) {
        try {
            RetrievalResult result = retriever.retrieve(query, topK);
            return result == null ? RetrievalResult.empty() : result;
        } catch (RuntimeException e) {
            log.warn("Trợ lý Senpai: retrieval failed: {}", e.toString());
            return RetrievalResult.empty();
        }
    }

    /** The question as stored: NFC, invisible characters dropped, spaces (Unicode too) merged; 2–500 characters. */
    static String question(String raw) {
        String text = tidy(raw);
        int length = text.codePointCount(0, text.length());
        if (length < QUESTION_MIN || length > QUESTION_MAX) {
            throw ApiException.invalid(QUESTION_RULE, Map.of("question", QUESTION_RULE));
        }
        return text;
    }

    /** NFC, invisible characters dropped, spaces (Unicode too) merged, stripped; "" for null. */
    private static String tidy(String raw) {
        String text = raw == null ? "" : Normalizer.normalize(raw, Normalizer.Form.NFC);
        return SPACES.matcher(INVISIBLE.matcher(text).replaceAll("")).replaceAll(" ").strip();
    }

    static String title(String question) {
        return cut(question, TITLE_MAX);
    }

    private static List<RetrievalHit> hits(List<RetrievedChunk> passages) {
        return passages.stream().map(p -> new RetrievalHit(p.chunkId(), p.score(), p.vectorRank(), p.keywordRank(),
                round(p.cosine()), round(p.coverage()))).toList();
    }

    /** Three decimals, null kept. */
    private static Double round(Double value) {
        return value == null || value.isNaN() || value.isInfinite() ? null : Math.round(value * 1000) / 1000.0;
    }

    /** The passages as sources numbered 1.., one per document and heading. */
    private static List<StoredCitation> distinct(List<RetrievedChunk> passages) {
        List<StoredCitation> result = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (RetrievedChunk passage : passages) {
            if (seen.add(key(passage))) {
                result.add(citation(result.size() + 1, passage));
            }
        }
        return List.copyOf(result);
    }

    private static String key(RetrievedChunk passage) {
        return passage.documentId() + "|" + (passage.heading() == null ? "" : passage.heading().strip());
    }

    /** A source; the reading of a letter and the "Khẩn cấp" list are no passages of the knowledge base (ids null). */
    private static StoredCitation citation(int n, RetrievedChunk passage) {
        boolean outside = AssistantPrompts.LETTER_SOURCE.equals(passage.sourceType())
                || ContactQuestions.SOURCE.equals(passage.sourceType());
        return new StoredCitation(n, outside ? null : passage.chunkId(), outside ? null : passage.documentId(),
                passage.sourceType(), passage.title(), passage.heading(), passage.link(), passage.sourceUrl());
    }

    /** The first ~{@value #QUOTE_CHARS} characters of a passage on one line, cut at a space, "…" when cut. */
    private static String excerpt(String content) {
        String text = content == null ? "" : SPACES.matcher(content).replaceAll(" ").strip();
        return cutText(text, QUOTE_CHARS);
    }

    /** At most {@code max} characters (code points): cut at the last space in the last fifth, "…" added. */
    static String cutText(String text, int max) {
        if (text == null) {
            return "";
        }
        if (text.codePointCount(0, text.length()) <= max) {
            return text;
        }
        String head = text.substring(0, text.offsetByCodePoints(0, max - 1));
        int space = Math.max(head.lastIndexOf(' '), head.lastIndexOf('\n'));
        if (space > head.length() * 4 / 5) {
            head = head.substring(0, space);
        }
        return head.stripTrailing() + "…";
    }

    /** At most {@code max} characters (code points), "…" when cut, never inside a word unless it is that long. */
    static String cut(String text, int max) {
        return cutText(text == null ? "" : text.strip(), max);
    }

    private JsonNode object(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        try {
            JsonNode node = json.readTree(text);
            return node != null && node.isObject() ? node : null;
        } catch (JsonProcessingException e) {
            return null;
        }
    }

    private String write(Object value) {
        try {
            return json.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Could not write the assistant's JSON", e);
        }
    }

    private LocalDate today() {
        return LocalDate.ofInstant(clock.instant(), JAPAN);
    }

    /** DATETIME keeps seconds: MySQL would round .5 s up. */
    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.SECONDS);
    }

    private static int elapsed(long started) {
        return (int) Math.min(Integer.MAX_VALUE, (System.nanoTime() - started) / 1_000_000);
    }

    private static ApiException notFound(String message) {
        return new ApiException(HttpStatus.NOT_FOUND, message);
    }
}
