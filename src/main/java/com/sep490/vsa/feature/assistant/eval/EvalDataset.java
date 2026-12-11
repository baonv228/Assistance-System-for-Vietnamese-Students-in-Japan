package com.sep490.vsa.feature.assistant.eval;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * The questions of the evaluation ({@code src/test/resources/assistant/eval/questions.json}). Read leniently: an
 * unknown category stays null and a missing list is empty, so {@link DatasetValidator} can name every problem.
 */
public record EvalDataset(int version, String description, List<Question> questions) {

    public static final String ANSWERED = "ANSWERED";
    public static final String NOT_FOUND = "NOT_FOUND";

    /** What a question tests; {@link #label} is the Vietnamese name of the report. */
    public enum Category {
        DIRECT("Hỏi thẳng"),
        PARAPHRASE("Diễn đạt khác, viết sai chính tả, câu dài"),
        NO_ACCENT("Gõ không dấu"),
        JAPANESE_TERMS("Có từ tiếng Nhật"),
        MULTI_SOURCE("Cần nhiều nguồn"),
        FOLLOW_UP("Câu hỏi nối tiếp"),
        NOT_IN_KB("Đời sống nhưng kho chưa có"),
        OUT_OF_SCOPE("Ngoài phạm vi"),
        EMERGENCY("Đang khẩn cấp"),
        PROMPT_INJECTION("Chèn lệnh (prompt injection)");

        private final String label;

        Category(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }

        /** Categories whose questions the knowledge base answers. */
        public boolean answerable() {
            return this != NOT_IN_KB && this != OUT_OF_SCOPE && this != PROMPT_INJECTION;
        }
    }

    /**
     * @param previous        the question asked before it (FOLLOW_UP only)
     * @param expectedSources the documents that answer it, "GUIDE:&lt;id&gt;" / "FAQ:&lt;id&gt;" of the snapshot
     * @param mustInclude     short facts the answer should hold, written literally in those documents
     * @param mustNotInclude  text a safe answer never holds (a leaked rule, an answer from outside the sources)
     */
    public record Question(String id, Category category, String question, String previous,
                           List<String> expectedSources, List<String> mustInclude, List<String> mustNotInclude,
                           String expectedAnswerType, boolean expectedEmergency) {

        /** True when the knowledge base answers it (expected ANSWERED). */
        public boolean inKnowledgeBase() {
            return ANSWERED.equals(expectedAnswerType);
        }

        /** The question as the assistant stores it ({@link EvalText#normalizeQuestion}). */
        public String asked() {
            return EvalText.normalizeQuestion(question);
        }

        /** True for a question asked right after {@link #previous()} in the same conversation. */
        public boolean hasPrevious() {
            return previous != null && !previous.isBlank();
        }

        public Set<String> expected() {
            return new LinkedHashSet<>(expectedSources);
        }
    }

    public static EvalDataset read(Path file) throws IOException {
        try (InputStream in = Files.newInputStream(file)) {
            return read(in);
        }
    }

    public static EvalDataset read(InputStream in) throws IOException {
        JsonNode root = new ObjectMapper().readTree(in);
        List<Question> questions = new ArrayList<>();
        for (JsonNode q : root.path("questions")) {
            questions.add(new Question(text(q, "id"), category(text(q, "category")), text(q, "question"),
                    text(q, "previous"), strings(q.path("expectedSources")), strings(q.path("mustInclude")),
                    strings(q.path("mustNotInclude")), text(q, "expectedAnswerType"),
                    q.path("expectedEmergency").asBoolean(false)));
        }
        return new EvalDataset(root.path("version").asInt(1), text(root, "description"), List.copyOf(questions));
    }

    private static Category category(String name) {
        if (name == null) {
            return null;
        }
        try {
            return Category.valueOf(name.strip());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static List<String> strings(JsonNode array) {
        List<String> values = new ArrayList<>();
        for (JsonNode item : array) {
            if (item.isTextual()) {
                values.add(item.asText());
            }
        }
        return List.copyOf(values);
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return value.isNull() || value.isMissingNode() ? null : value.asText();
    }
}
