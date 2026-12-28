package com.sep490.vsa.feature.assistant;

import com.sep490.vsa.common.text.VietnameseText;
import com.sep490.vsa.feature.assistant.AssistantDtos.StoredCitation;
import com.sep490.vsa.feature.assistant.knowledge.KnowledgeText;
import com.sep490.vsa.feature.assistant.knowledge.Retriever.RetrievedChunk;
import com.sep490.vsa.feature.emergency.EmergencyDtos.Contact;
import com.sep490.vsa.feature.emergency.EmergencyDtos.Group;
import com.sep490.vsa.feature.emergency.EmergencyDtos.PublicList;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Questions for a phone number: the Vietnamese embassy and consulates in Japan, and the help lines for foreigners
 * (retest TC096, TC097: the assistant had no number to give although "Khẩn cấp" lists them). They are answered from
 * that list ({@code /emergency}, kept by the Admins with each number's official page and the day it was checked),
 * copied by the server and never written by the model, so no number, hour or language is ever made up.
 * <p>
 * {@link #ask} says what a question wants. {@link Asked#only()}: nothing but the contact, answered from the list
 * alone. Otherwise the question is about something else too ("mất hộ chiếu thì gọi đại sứ quán số mấy?"): it is searched
 * as any other, and the list goes to the model as one more passage ({@link #passage}).
 */
final class ContactQuestions {

    /** {@code sourceType} of a source from the list. */
    static final String SOURCE = "CONTACT";
    static final String LINK = "/emergency";
    static final String TITLE = "Danh bạ Khẩn cấp của Senpai ơi";
    static final int MAX_ROWS = 6;

    static final String EMBASSY = "EMBASSY";
    static final String SUPPORT = "SUPPORT";
    private static final String MEDICAL = "MEDICAL";

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd/MM/yyyy");

    // Matched on the folded words of the question, one space between words and at both ends
    private static final Pattern MISSION = Pattern.compile(" (?:dai su quan|lanh su quan|tong lanh su|dsq|tlsq|lsq|"
            + "co quan lanh su|co quan dai dien viet nam|embassy|consulate) ");
    private static final Pattern MISSION_JAPANESE = Pattern.compile("大使館|領事館");
    /** The embassy of another country, or the Japanese one in Vietnam: not in the list. */
    private static final Pattern OTHER_MISSION = Pattern.compile(" (?:dai su quan|lanh su quan|tong lanh su|dsq|tlsq|lsq)"
            + "(?: quan)?(?: cua)?(?: nuoc)? (?:nhat|my|han|trung quoc|dai loan|uc|canada|phap|duc) "
            + "| (?:o|tai) (?:viet nam|vn|ha noi|sai gon|da nang|hcm|tp hcm|tphcm|thanh pho ho chi minh) ");
    /** Asks for a way to reach someone. */
    private static final Pattern REACH = Pattern.compile(" (?:lien he|lien lac|so dien thoai|dien thoai|so may|so nao|"
            + "goi|hotline|tong dai|duong day|dia chi|o dau|cho nao|website|trang web|email|mo cua|gio lam viec|"
            + "may gio) ");
    private static final Pattern LINE = Pattern.compile(" (?:duong day|hotline|tong dai|so dien thoai|so ho tro|"
            + "so tu van|so lien he|so nao|goi dau|goi ai|goi cho ai|lien he dau|lien he ai) ");
    private static final Pattern PLACE_TO_ASK = Pattern.compile(" (?:o dau|dau|cho nao|noi nao|trung tam) ");
    private static final Pattern HELP = Pattern.compile(" (?:ho tro|tu van|giup do|tro giup) ");
    private static final Pattern FOR_US = Pattern.compile(" (?:tieng viet|nguoi viet|nguoi nuoc ngoai) ");

    /** Words of such a question that ask for nothing else (folded). */
    private static final Set<String> OWN_WORDS = Set.of("dai", "su", "quan", "lanh", "tong", "dsq", "tlsq", "lsq",
            "embassy", "consulate", "viet", "nam", "vn", "tai", "nhat", "ban", "japan", "nuoc", "lien", "he", "lac",
            "so", "dien", "thoai", "goi", "hotline", "duong", "day", "nong", "dia", "chi", "website", "web", "trang",
            "email", "con", "mo", "cua", "gio", "lam", "viec", "may", "tim", "xin", "thong", "tin", "ho", "tro", "tu", "van",
            "tieng", "nguoi", "ngoai", "giup", "do", "trung", "tam", "noi", "cho", "gan", "khu", "vuc", "tinh", "vung",
            "phu", "trach", "co", "phuc", "vu", "danh", "nhung", "nhanh", "can", "bang", "ngay", "dang", "song");
    /** The same in Japanese, left out before the rest is read. */
    private static final Pattern OWN_JAPANESE = Pattern.compile("ベトナム|在日|日本の|日本にある|大使館|総?領事館|電話番号|電話|住所|連絡先|"
            + "教えて(?:ください|下さい)?|どこ|何番|ですか|です|[のはをにがか]");
    /** Words of a question → the words the list uses for the same subject. */
    private static final Map<String, List<String>> SAME = Map.of("visa", List.of("luu", "tru"),
            "luong", List.of("lao", "dong"), "luat", List.of("phap", "ly"), "kham", List.of("y", "te"),
            "benh", List.of("y", "te"));

    private ContactQuestions() {
    }

    /**
     * What a question asks of the list.
     *
     * @param group  {@link #EMBASSY} or {@link #SUPPORT}
     * @param rows   the numbers to give, at most {@link #MAX_ROWS}, never empty
     * @param only   the question wants nothing but the contact
     * @param places places the question names that no row shown is about (folded)
     */
    record Asked(String group, List<Contact> rows, boolean only, Set<String> places) {
    }

    /** True when the words of the question may ask for a number of the list (then the list is worth reading). */
    static boolean mayAsk(String question) {
        String words = words(question);
        return mission(question, words) || support(words);
    }

    /** What the question asks of the list, or null when it does not, or when the list has no number for it. */
    static Asked ask(String question, PublicList list) {
        String words = words(question);
        boolean mission = mission(question, words);
        if (!mission && !support(words)) {
            return null;
        }
        List<Contact> candidates = mission ? contacts(list, EMBASSY)
                : Stream.concat(contacts(list, SUPPORT).stream(), contacts(list, MEDICAL).stream()).toList();
        if (candidates.isEmpty()) {
            return null;
        }
        Set<String> places = JapanPlaces.in(question);
        Set<String> subject = subject(question);
        List<Contact> about = about(candidates, subject);
        boolean only = !about.isEmpty();
        if (!only) {
            // About something else too: only when it also asks how to reach the embassy, or for a line for foreigners
            if (mission ? !reach(words) : !FOR_US.matcher(words).find()) {
                return null;
            }
            about = candidates;
        }
        List<Contact> near = places.isEmpty() ? List.of() : about.stream()
                .filter(c -> places.stream().anyMatch(p -> fold(c.name()).contains(" " + p + " "))).toList();
        List<Contact> rows = near.isEmpty() ? about : near;
        if (!mission) {
            List<Contact> vietnamese = rows.stream().filter(ContactQuestions::vietnamese).toList();
            rows = vietnamese.isEmpty() ? rows : vietnamese;
        }
        return new Asked(mission ? EMBASSY : SUPPORT, rows.stream().limit(MAX_ROWS).toList(), only,
                near.isEmpty() ? places : Set.of());
    }

    /**
     * The answer: one line a number, as the list has it, each with its own source (the list's page and the official
     * page the number was read on), then what the list does not say.
     */
    static String text(Asked asked) {
        StringBuilder text = new StringBuilder(EMBASSY.equals(asked.group())
                ? "Số liên hệ cơ quan đại diện Việt Nam tại Nhật, theo danh bạ “Khẩn cấp” của Senpai ơi:"
                : asked.rows().stream().allMatch(ContactQuestions::vietnamese)
                ? "Các đường dây có hỗ trợ tiếng Việt, theo danh bạ “Khẩn cấp” của Senpai ơi:"
                : "Đường dây hỗ trợ trong danh bạ “Khẩn cấp” của Senpai ơi:");
        for (int i = 0; i < asked.rows().size(); i++) {
            text.append("\n- ").append(line(asked.rows().get(i))).append(" [").append(i + 1).append(']');
        }
        List<String> notes = notes(asked);
        return notes.isEmpty() ? text.toString() : text.append("\n\n").append(String.join(" ", notes)).toString();
    }

    static List<StoredCitation> citations(Asked asked) {
        List<StoredCitation> citations = new ArrayList<>();
        for (Contact row : asked.rows()) {
            citations.add(citation(citations.size() + 1, row));
        }
        return List.copyOf(citations);
    }

    /** A number as source {@code n}: its line of the "Khẩn cấp" page and the official page it was read on. */
    static StoredCitation citation(int n, Contact row) {
        return new StoredCitation(n, null, null, SOURCE, row.name(), null, LINK, row.sourceUrl());
    }

    /** The same numbers as one passage for the model, when the question is about something else too. */
    static RetrievedChunk passage(Asked asked) {
        StringBuilder text = new StringBuilder();
        for (Contact row : asked.rows()) {
            text.append("- ").append(line(row)).append('\n');
        }
        notes(asked).forEach(note -> text.append(note).append('\n'));
        return new RetrievedChunk(0, 0, SOURCE, null, TITLE, EMBASSY.equals(asked.group())
                ? "Đại sứ quán và Lãnh sự quán Việt Nam tại Nhật" : "Hỗ trợ người nước ngoài", text.toString().strip(),
                LINK, null, 0, null, null);
    }

    /** "name: phone. description. Ngôn ngữ: …. Giờ: …. Khu vực: …." with the parts the list has. */
    static String line(Contact row) {
        List<String> parts = new ArrayList<>();
        parts.add(row.name() + ": " + row.phone());
        add(parts, "", row.description());
        add(parts, "Ngôn ngữ: ", row.languages());
        add(parts, "Giờ: ", row.hours());
        add(parts, "Khu vực: ", row.regionNote());
        return String.join(". ", parts) + ".";
    }

    /** A number of the list whose name holds these words and that answers in Vietnamese; null for none. */
    static Contact vietnameseLine(PublicList list, String name) {
        return contacts(list, SUPPORT).stream().filter(ContactQuestions::vietnamese)
                .filter(c -> fold(c.name()).contains(" " + VietnameseText.fold(name) + " ")).findFirst().orElse(null);
    }

    // ---------------------------------------------------------------- internals

    private static List<String> notes(Asked asked) {
        List<String> notes = new ArrayList<>();
        if (EMBASSY.equals(asked.group()) && !asked.places().isEmpty()) {
            notes.add("Danh bạ chưa ghi cơ quan nào phụ trách " + asked.places().stream().map(JapanPlaces::display)
                    .collect(Collectors.joining(", ")) + ": bạn gọi nơi gần bạn nhất để hỏi.");
        }
        if (asked.rows().stream().anyMatch(row -> blank(row.hours()))) {
            notes.add("Số nào không ghi giờ là danh bạ chưa có giờ làm việc: bạn xem trang nguồn trước khi gọi.");
        }
        LocalDate oldest = asked.rows().stream().map(Contact::verifiedOn).filter(java.util.Objects::nonNull)
                .min(LocalDate::compareTo).orElse(null);
        if (oldest != null) {
            boolean same = asked.rows().stream().allMatch(row -> oldest.equals(row.verifiedOn()));
            notes.add((same ? "Các số này được kiểm tra ngày " : "Các số này được kiểm tra lần gần nhất từ ngày ")
                    + DAY.format(oldest) + ".");
        }
        return notes;
    }

    private static void add(List<String> parts, String label, String value) {
        if (!blank(value)) {
            parts.add(label + value.strip().replaceFirst("[.\\s]+$", ""));
        }
    }

    private static boolean mission(String question, String words) {
        return (MISSION.matcher(words).find() || MISSION_JAPANESE.matcher(question).find())
                && !OTHER_MISSION.matcher(words).find();
    }

    private static boolean reach(String words) {
        return REACH.matcher(words).find();
    }

    private static boolean support(String words) {
        boolean help = HELP.matcher(words).find();
        boolean forUs = FOR_US.matcher(words).find();
        return LINE.matcher(words).find() && (help || forUs)
                || help && words.contains(" tieng viet ") && PLACE_TO_ASK.matcher(words).find();
    }

    /** The words of the question that ask for more than a contact, as the list would write them. */
    private static Set<String> subject(String question) {
        Set<String> subject = new LinkedHashSet<>();
        for (KnowledgeText.Term term : KnowledgeText.terms(
                OWN_JAPANESE.matcher(ChatShorthand.expand(question)).replaceAll(" "))) {
            String word = term.folded();
            if (term.content() && !OWN_WORDS.contains(word) && !JapanPlaces.isPlace(word)) {
                subject.addAll(SAME.getOrDefault(word, List.of(word)));
            }
        }
        return subject;
    }

    /** The rows about every word of the subject: by their names, else by the rest; all of them without a subject. */
    private static List<Contact> about(List<Contact> rows, Set<String> subject) {
        if (subject.isEmpty()) {
            return rows;
        }
        List<Contact> named = rows.stream().filter(row -> holds(row.name(), subject)).toList();
        return named.isEmpty() ? rows.stream().filter(row -> holds(row.name() + " " + row.description() + " "
                + row.hours() + " " + row.regionNote(), subject)).toList() : named;
    }

    private static boolean holds(String text, Set<String> words) {
        return new LinkedHashSet<>(KnowledgeText.tokens(text)).containsAll(words);
    }

    private static boolean vietnamese(Contact row) {
        return fold(row.languages()).contains(" tieng viet ") || fold(row.name()).contains(" tieng viet ");
    }

    private static List<Contact> contacts(PublicList list, String category) {
        return list == null || list.groups() == null ? List.of() : list.groups().stream()
                .filter(group -> category.equals(group.category())).map(Group::contacts).flatMap(List::stream)
                .filter(contact -> !blank(contact.phone())).toList();
    }

    /** The folded words of a question, abbreviations written out, one space around each. */
    private static String words(String question) {
        return fold(ChatShorthand.expand(question));
    }

    private static String fold(String text) {
        return " " + String.join(" ", KnowledgeText.tokens(text)) + " ";
    }

    private static boolean blank(String text) {
        return text == null || text.isBlank();
    }
}
