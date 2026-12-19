package com.sep490.vsa.feature.assistant.eval;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sep490.vsa.feature.assistant.knowledge.Chunker;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * The knowledge base of senpaioi.com as its public API showed it ({@code src/test/resources/assistant/
 * live-kb-snapshot.json}, the file {@code LiveKbSnapshot} of the tests reads too), with what the evaluation needs to
 * put it back into a database: the stage and topic names and every checklist task with its "preparationEnabled" flag.
 */
public record EvalSnapshot(String fetchedAt, List<GuideRow> guides, List<FaqRow> faqs) {

    /** A published guide; {@code tasks} = its checklist, shown (and indexed) only when {@code preparationEnabled}. */
    public record GuideRow(long id, String title, String summary, String stageName, String topicName, String sourceUrl,
                           boolean preparationEnabled, List<Chunker.Section> sections, List<Chunker.Task> tasks) {

        /** The guide as its public page shows it (the checklist only when enabled). */
        public Chunker.Guide toGuide() {
            return new Chunker.Guide(id, title, summary, stageName, topicName, sourceUrl, sections,
                    preparationEnabled ? tasks : List.of());
        }
    }

    /** A published FAQ entry; {@code answers} = the answers kept with it (the USED faq_sources rows), oldest first. */
    public record FaqRow(long id, String question, String answer, List<String> answers) {

        public Chunker.Faq toFaq() {
            return new Chunker.Faq(id, question, answer, answers);
        }
    }

    public static EvalSnapshot read(Path file) throws IOException {
        try (InputStream in = Files.newInputStream(file)) {
            return read(in);
        }
    }

    public static EvalSnapshot read(InputStream in) throws IOException {
        JsonNode root = new ObjectMapper().readTree(in);
        List<GuideRow> guides = new ArrayList<>();
        for (JsonNode g : root.path("guides")) {
            List<Chunker.Section> sections = new ArrayList<>();
            for (JsonNode s : g.path("sections")) {
                sections.add(new Chunker.Section(text(s, "heading"), text(s, "content")));
            }
            List<Chunker.Task> tasks = new ArrayList<>();
            for (JsonNode t : g.path("preparationTasks")) {
                tasks.add(new Chunker.Task(text(t, "title"), text(t, "notes")));
            }
            guides.add(new GuideRow(g.path("id").asLong(), text(g, "title"), text(g, "summary"), text(g, "stageName"),
                    text(g, "topicName"), text(g, "sourceUrl"), g.path("preparationEnabled").asBoolean(false),
                    List.copyOf(sections), List.copyOf(tasks)));
        }
        List<FaqRow> faqs = new ArrayList<>();
        for (JsonNode f : root.path("faqs")) {
            List<String> answers = new ArrayList<>();
            for (JsonNode a : f.path("answers")) {
                String content = text(a, "content");
                if (content != null) {
                    answers.add(content);
                }
            }
            faqs.add(new FaqRow(f.path("id").asLong(), text(f, "question"), text(f, "answer"), List.copyOf(answers)));
        }
        guides.sort(Comparator.comparingLong(GuideRow::id));
        faqs.sort(Comparator.comparingLong(FaqRow::id));
        return new EvalSnapshot(text(root, "fetchedAt"), List.copyOf(guides), List.copyOf(faqs));
    }

    /** Guides by id, then FAQ entries by id that have an answer: the order the database numbers them in. */
    public List<Chunker.Document> documents() {
        List<Chunker.Document> documents = new ArrayList<>();
        guides.forEach(g -> documents.add(Chunker.guide(g.toGuide())));
        faqs.stream().map(f -> Chunker.faq(f.toFaq())).filter(Objects::nonNull).forEach(documents::add);
        return documents;
    }

    /** {@link #documents()} by key ("GUIDE:22", "FAQ:8"). */
    public Map<String, Chunker.Document> documentsByKey() {
        Map<String, Chunker.Document> byKey = new LinkedHashMap<>();
        for (Chunker.Document document : documents()) {
            byKey.put(EvalText.docKey(document.sourceType(), document.sourceId()), document);
        }
        return byKey;
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return value.isNull() || value.isMissingNode() ? null : value.asText();
    }
}
