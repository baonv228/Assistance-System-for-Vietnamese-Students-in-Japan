package com.sep490.vsa.feature.quest;

import com.sep490.vsa.feature.phrase.PhraseOfDayService;
import com.sep490.vsa.feature.quest.QuestDtos.Action;
import com.sep490.vsa.feature.quest.QuestDtos.QuestPhrase;
import com.sep490.vsa.feature.quest.QuestRepository.GroupStat;
import com.sep490.vsa.feature.quest.QuestRepository.TopicStat;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * The quest codes of "Nhiệm vụ hằng ngày" (contract 3.3), one {@link QuestRule} each. "Mục" is always an entry of the
 * library (Mẫu câu or Từ vựng, not deleted); "trả lời" is a flash card answer, "Chưa thuộc" or "Đã thuộc". The
 * "Luyện tập" filters of the action mean what the page and the app mean: {@code status} "new" = no answer kept,
 * "learning" = "Chưa thuộc", "learned" = "Đã thuộc".
 * <p>
 * Since 30/11/2026 (QUEST_DAILY_DECK.md) a new day holds FLASH_REVIEW and LISTEN_PHRASES only, both with entries of
 * their own chosen from what the Member is interested in ({@link QuestDeck}). LEARN_NEW, REVIEW_LEARNING, PHRASE_OF_DAY
 * (and TOPIC, not offered since 23/11/2026) are not offered any more, but their rules stay: the days made before still
 * show and count them, and the test-only API can still make them.
 * <p>
 * TOPIC, LEARN_NEW and REVIEW_LEARNING may be about one "Luyện tập" group ({@link QuestGroup}: a learning topic or a
 * place category), chosen by {@link QuestGenerator} from what the Member is interested in ({@link QuestInterests});
 * they then only count the entries of that group, and their title, description and action name it. Without a group
 * LEARN_NEW and REVIEW_LEARNING take the whole library, as before.
 * <p>
 * Titles and descriptions are the texts agreed with the mobile app; the title is kept with the quest row.
 */
final class QuestRules {

    static final String FLASH_REVIEW = "FLASH_REVIEW";
    static final String LEARN_NEW = "LEARN_NEW";
    static final String REVIEW_LEARNING = "REVIEW_LEARNING";
    static final String TOPIC = "TOPIC";
    static final String PHRASE_OF_DAY = "PHRASE_OF_DAY";
    static final String LISTEN_PHRASES = "LISTEN_PHRASES";

    /** The only event so far: the Member listened to a phrase (one of LISTEN_PHRASES's, or the phrase of the day). */
    static final String LISTEN = "LISTEN";

    private QuestRules() {
    }

    /** Every rule by its code. */
    static Map<String, QuestRule> byCode(List<QuestRule> rules) {
        return rules.stream().collect(Collectors.toMap(QuestRule::code, Function.identity(), (a, b) -> a,
                LinkedHashMap::new));
    }

    /** " chủ đề “Thanh toán”" / " địa điểm “Ga tàu”" for a quest about a group, "" otherwise. */
    private static String quotedGroup(Map<String, Object> params) {
        return QuestGroup.of(params).map(g -> " " + g.noun() + " “" + QuestGroup.nameOf(params) + "”").orElse("");
    }

    /** " của chủ đề Thanh toán" / " của địa điểm Ga tàu" for a quest about a group, "" otherwise. */
    private static String ofGroup(Map<String, Object> params) {
        return QuestGroup.of(params).map(g -> " của " + g.noun() + " " + QuestGroup.nameOf(params)).orElse("");
    }

    /** The "Luyện tập" action of a quest: its group's filters (none without a group) and this status. */
    private static Action practiceIn(Map<String, Object> params, String status) {
        return QuestGroup.of(params)
                .map(g -> Action.practice(g.by(), g.id(), QuestGroup.nameOf(params), "", status))
                .orElseGet(() -> Action.practice("", "", "", "", status));
    }

    /**
     * "Ôn {n} thẻ ghi nhớ" (fixed, every day): an answer of an entry of the day's deck ({@code params.phraseIds},
     * chosen by {@link QuestDeck} from the Member's interests when the day was made), each entry once, wherever it is
     * answered ("Luyện tập" or the quest). A row made before decks existed (30/11/2026) has none and counts any answer
     * of an entry not counted yet, as it did then (so does a day forced with codes no longer offered). Possible with
     * one entry in the library; the target is the deck's size, without a deck at most the library's size.
     * <p>
     * The action stays "Luyện tập" without filters: an app of before {@code quests[].phrases} opens the whole library
     * and the deck's cards still count when they come up; a newer app opens exactly the deck.
     */
    @Component
    static class FlashReview implements QuestRule {

        private final QuestRepository repository;

        FlashReview(QuestRepository repository) {
            this.repository = repository;
        }

        @Override
        public String code() {
            return FLASH_REVIEW;
        }

        @Override
        public Plan plan(long userId, LocalDate day, int fullTarget) {
            return new Plan(repository.libraryCount(), Map.of());
        }

        @Override
        public String title(int target, Map<String, Object> params) {
            return "Ôn " + target + " thẻ ghi nhớ";
        }

        @Override
        public String description(int target, Map<String, Object> params) {
            if (!QuestRule.hasDeck(params)) {
                return "Trả lời " + target + " thẻ khác nhau, Chưa thuộc hay Đã thuộc đều được.";
            }
            boolean interest = QuestGenerator.REASON_INTEREST.equals(QuestRule.textParam(params,
                    QuestGenerator.REASON));
            return "Trả lời " + target + (interest ? " thẻ chọn theo chủ đề bạn quan tâm" : " thẻ chọn cho bạn hôm nay")
                    + ", Chưa thuộc hay Đã thuộc đều được.";
        }

        @Override
        public Action action(int target, Map<String, Object> params) {
            return Action.practice("", "", "", "", "");
        }

        @Override
        public boolean countsAnswer(Answer answer, Map<String, Object> params) {
            return !QuestRule.hasDeck(params) || QuestRule.deck(params).contains(answer.phraseId());
        }
    }

    /**
     * "Nghe {n} câu tiếng Nhật" (30/11/2026, QUEST_DAILY_DECK.md): the event LISTEN with one of the day's phrases
     * ({@code params.phraseIds}, chosen by {@link QuestDeck} from the Member's interests when the day was made, kind
     * PHRASE preferred), each phrase once. A phrase deleted during the day no longer counts (the app no longer shows
     * it); the target stays. Listening to another phrase (the phrase of the day on the Home, say) only counts when it
     * happens to be one of them; flash card answers never count. Possible with one entry in the library; the target is
     * the number of phrases (at most the library's size).
     * <p>
     * {@code quests[].phrase}, for an app of before {@code quests[].phrases}, is the first phrase not counted yet: such
     * an app listens to it, reads the day again and gets the next one.
     */
    @Component
    static class ListenPhrases implements QuestRule {

        private final QuestRepository repository;

        ListenPhrases(QuestRepository repository) {
            this.repository = repository;
        }

        @Override
        public String code() {
            return LISTEN_PHRASES;
        }

        @Override
        public Plan plan(long userId, LocalDate day, int fullTarget) {
            return new Plan(repository.libraryCount(), Map.of());
        }

        @Override
        public String title(int target, Map<String, Object> params) {
            return "Nghe " + target + " câu tiếng Nhật";
        }

        @Override
        public String description(int target, Map<String, Object> params) {
            return "Bấm Nghe ở từng câu, mỗi câu một lần.";
        }

        @Override
        public Action action(int target, Map<String, Object> params) {
            return Action.listen();
        }

        @Override
        public boolean countsEvent(Event event, Map<String, Object> params) {
            return LISTEN.equals(event.type()) && QuestRule.deck(params).contains(event.phraseId())
                    && repository.inLibrary(event.phraseId());
        }

        @Override
        public Long phraseId(Map<String, Object> params, List<QuestPhrase> deck) {
            return deck.stream().filter(p -> !p.done()).findFirst().or(() -> deck.stream().findFirst())
                    .map(QuestPhrase::id).orElse(null);
        }
    }

    /**
     * "Thuộc {n} mục mới" (or "Thuộc {n} mục mới chủ đề “…”" about a group): an answer "Đã thuộc" for an entry (of the
     * group) that was not "Đã thuộc" right before and never counted for this quest on any day (so "Bỏ đánh dấu" then
     * "Đã thuộc" again never pays twice). Possible when that many entries qualify. The app is sent to the entries
     * without an answer ("new") when there are enough of them, else to "Chưa thuộc"; worked out again on every read.
     */
    @Component
    static class LearnNew implements QuestRule {

        private final QuestRepository repository;

        LearnNew(QuestRepository repository) {
            this.repository = repository;
        }

        @Override
        public String code() {
            return LEARN_NEW;
        }

        @Override
        public Plan plan(long userId, LocalDate day, int fullTarget) {
            int eligible = repository.notLearnedNeverCounted(userId, LEARN_NEW);
            if (eligible == 0) {
                return Plan.none();
            }
            int target = Math.min(fullTarget, eligible);
            String status = repository.unansweredCount(userId) >= target ? "new" : "learning";
            return new Plan(eligible, Map.of("status", status));
        }

        @Override
        public boolean followsGroups() {
            return true;
        }

        @Override
        public int eligibleIn(GroupStat group) {
            return group.learnNewEligible();
        }

        @Override
        public Map<String, Object> paramsIn(GroupStat group, int target) {
            Map<String, Object> params = QuestRule.groupParams(group.group(), group.name());
            params.put("status", group.freshNotCounted() >= target ? "new" : "learning");
            return params;
        }

        @Override
        public String title(int target, Map<String, Object> params) {
            return "Thuộc " + target + " mục mới" + quotedGroup(params);
        }

        @Override
        public String description(int target, Map<String, Object> params) {
            return "Chọn “Đã thuộc” cho " + target + " mục bạn chưa thuộc" + ofGroup(params) + ".";
        }

        @Override
        public Action action(int target, Map<String, Object> params) {
            String status = QuestRule.textParam(params, "status");
            return practiceIn(params, status.isEmpty() ? "new" : status);
        }

        /**
         * The "Luyện tập" list that can still finish the quest, worked out on every read against what is left
         * (target − progress), within the quest's group if it has one: "new" (no mark) when enough entries not counted
         * yet are there, else "learning" ("Chưa thuộc"), else no filter (both together). The status kept when the day
         * was made could send the Member to a list too short, e.g. after answering "Chưa thuộc" to the new entries in
         * FLASH_REVIEW.
         */
        @Override
        public Action actionNow(long userId, int target, int progress, Map<String, Object> params) {
            int left = Math.max(1, target - progress);
            QuestGroup group = QuestGroup.of(params).orElse(null);
            String status = repository.notCountedFor(userId, LEARN_NEW, false, group) >= left ? "new"
                    : repository.notCountedFor(userId, LEARN_NEW, true, group) >= left ? "learning" : "";
            return practiceIn(params, status);
        }

        @Override
        public boolean countsAnswer(Answer answer, Map<String, Object> params) {
            return answer.learned() && !answer.wasLearned()
                    && QuestGroup.of(params).map(g -> repository.inGroup(answer.phraseId(), g)).orElse(true)
                    && !repository.everCounted(answer.userId(), LEARN_NEW, answer.phraseId());
        }
    }

    /**
     * "Luyện lại {n} thẻ “Chưa thuộc”" (or "… chủ đề “…”" about a group): any answer of an entry (of the group) that
     * was "Chưa thuộc" right before it (each entry once a day). Possible when the Member keeps that many entries as
     * "Chưa thuộc".
     */
    @Component
    static class ReviewLearning implements QuestRule {

        private final QuestRepository repository;

        ReviewLearning(QuestRepository repository) {
            this.repository = repository;
        }

        @Override
        public String code() {
            return REVIEW_LEARNING;
        }

        @Override
        public Plan plan(long userId, LocalDate day, int fullTarget) {
            return new Plan(repository.learningCount(userId), Map.of());
        }

        @Override
        public boolean followsGroups() {
            return true;
        }

        @Override
        public int eligibleIn(GroupStat group) {
            return group.learning();
        }

        @Override
        public String title(int target, Map<String, Object> params) {
            return "Luyện lại " + target + " thẻ “Chưa thuộc”" + quotedGroup(params);
        }

        @Override
        public String description(int target, Map<String, Object> params) {
            return "Luyện lại " + target + " thẻ đang ở trạng thái Chưa thuộc" + ofGroup(params) + ".";
        }

        @Override
        public Action action(int target, Map<String, Object> params) {
            return practiceIn(params, "learning");
        }

        @Override
        public boolean countsAnswer(Answer answer, Map<String, Object> params) {
            return answer.wasLearning()
                    && QuestGroup.of(params).map(g -> repository.inGroup(answer.phraseId(), g)).orElse(true);
        }
    }

    /**
     * "Ôn {n} thẻ chủ đề “…”" (or "Ôn {n} thẻ địa điểm “…”" for a place category): any answer of an entry of the group
     * chosen when the day was made (each entry once a day). The group: one the Member is interested in (chosen by
     * {@link QuestGenerator}); without one, the first learning topic of the Member's stage
     * ({@code app.quests.stage-topics}) holding at least the target (reason STAGE); else, among the topics holding the
     * target, the one with the most entries the Member does not keep as "Đã thuộc"; else (no topic that big) the
     * biggest topic, which is only taken with a lowered target.
     */
    @Component
    static class Topic implements QuestRule {

        private static final Comparator<TopicStat> MOST_TO_LEARN = Comparator
                .comparingInt(TopicStat::notLearned).reversed()
                .thenComparing(Comparator.comparingInt(TopicStat::entries).reversed())
                .thenComparing(TopicStat::id);
        private static final Comparator<TopicStat> BIGGEST = Comparator
                .comparingInt(TopicStat::entries).reversed()
                .thenComparing(Comparator.comparingInt(TopicStat::notLearned).reversed())
                .thenComparing(TopicStat::id);

        private final QuestRepository repository;
        private final QuestSettings settings;

        Topic(QuestRepository repository, QuestSettings settings) {
            this.repository = repository;
            this.settings = settings;
        }

        @Override
        public String code() {
            return TOPIC;
        }

        @Override
        public Plan plan(long userId, LocalDate day, int fullTarget) {
            List<TopicStat> topics = repository.topicStats(userId);
            if (topics.isEmpty()) {
                return Plan.none();
            }
            Map<String, TopicStat> byId = topics.stream()
                    .collect(Collectors.toMap(TopicStat::id, Function.identity(), (a, b) -> a));
            Optional<TopicStat> chosen = settings.topicsFor(repository.stage(userId)).stream()
                    .map(byId::get).filter(Objects::nonNull).filter(t -> t.entries() >= fullTarget).findFirst();
            boolean fromStage = chosen.isPresent();
            if (chosen.isEmpty()) {
                chosen = topics.stream().filter(t -> t.entries() >= fullTarget).min(MOST_TO_LEARN);
            }
            TopicStat topic = chosen.orElseGet(() -> topics.stream().min(BIGGEST).orElseThrow());
            Map<String, Object> params = QuestRule.groupParams(new QuestGroup(QuestGroup.TOPIC, topic.id()),
                    topic.name());
            if (fromStage) {
                params.put(QuestGenerator.REASON, QuestGenerator.REASON_STAGE);
            }
            return new Plan(topic.entries(), params);
        }

        @Override
        public boolean followsGroups() {
            return true;
        }

        @Override
        public int eligibleIn(GroupStat group) {
            return group.entries();
        }

        @Override
        public String title(int target, Map<String, Object> params) {
            return "Ôn " + target + " thẻ" + quotedGroup(params);
        }

        @Override
        public String description(int target, Map<String, Object> params) {
            return "Trả lời " + target + " thẻ khác nhau" + ofGroup(params) + ".";
        }

        @Override
        public Action action(int target, Map<String, Object> params) {
            return practiceIn(params, "");
        }

        @Override
        public boolean countsAnswer(Answer answer, Map<String, Object> params) {
            return QuestGroup.of(params).map(g -> repository.inGroup(answer.phraseId(), g)).orElse(false);
        }
    }

    /**
     * "Nghe câu tiếng Nhật hôm nay": the event LISTEN with the phrase of the day ({@link PhraseOfDayService}, the same
     * phrase as the Home all day), sent by the app or by "Nghe" on the web Home. Flash card answers never count.
     * Possible when the day has a phrase. Not offered for new days since 30/11/2026 (LISTEN_PHRASES instead).
     */
    @Component
    static class PhraseOfDay implements QuestRule {

        private final PhraseOfDayService phraseOfDay;

        PhraseOfDay(PhraseOfDayService phraseOfDay) {
            this.phraseOfDay = phraseOfDay;
        }

        @Override
        public String code() {
            return PHRASE_OF_DAY;
        }

        @Override
        public Plan plan(long userId, LocalDate day, int fullTarget) {
            return phraseOfDay.phraseOf(day)
                    .map(p -> new Plan(1, Map.<String, Object>of("phraseId", p.id())))
                    .orElseGet(Plan::none);
        }

        @Override
        public String title(int target, Map<String, Object> params) {
            return "Nghe câu tiếng Nhật hôm nay";
        }

        @Override
        public String description(int target, Map<String, Object> params) {
            return "Bấm Nghe để nghe câu hôm nay một lần.";
        }

        @Override
        public Action action(int target, Map<String, Object> params) {
            return Action.listen();
        }

        @Override
        public boolean countsEvent(Event event, Map<String, Object> params) {
            Long phraseId = QuestRule.longParam(params, "phraseId");
            return LISTEN.equals(event.type()) && phraseId != null && phraseId == event.phraseId();
        }

        @Override
        public Long phraseId(Map<String, Object> params) {
            return QuestRule.longParam(params, "phraseId");
        }
    }
}
