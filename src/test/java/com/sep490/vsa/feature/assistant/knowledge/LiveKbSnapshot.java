package com.sep490.vsa.feature.assistant.knowledge;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;

/**
 * The knowledge base of senpaioi.com as its public API showed it ({@code src/test/resources/assistant/
 * live-kb-snapshot.json}: every published guide of {@code /api/guides/{id}} and FAQ entry of {@code /api/faqs/{id}},
 * API field names kept, creators left out, {@code fetchedAt} at the top). Shared with the evaluation (V):
 * {@code LiveKbSnapshot.load().documents()} gives the passages the live index would hold, in the order the database
 * would number them (guides by id, then FAQ entries by id).
 */
public record LiveKbSnapshot(String fetchedAt, List<Chunker.Guide> guides, List<Chunker.Faq> faqs) {

    public static final String RESOURCE = "/assistant/live-kb-snapshot.json";

    public static LiveKbSnapshot load() {
        try (InputStream in = LiveKbSnapshot.class.getResourceAsStream(RESOURCE)) {
            if (in == null) {
                throw new IllegalStateException(RESOURCE + " is missing");
            }
            JsonNode root = new ObjectMapper().readTree(in);
            List<Chunker.Guide> guides = new ArrayList<>();
            for (JsonNode g : root.path("guides")) {
                List<Chunker.Section> sections = new ArrayList<>();
                for (JsonNode s : g.path("sections")) {
                    sections.add(new Chunker.Section(text(s, "heading"), text(s, "content")));
                }
                List<Chunker.Task> tasks = new ArrayList<>();
                if (g.path("preparationEnabled").asBoolean(false)) {
                    for (JsonNode t : g.path("preparationTasks")) {
                        tasks.add(new Chunker.Task(text(t, "title"), text(t, "notes")));
                    }
                }
                guides.add(new Chunker.Guide(g.path("id").asLong(), text(g, "title"), text(g, "summary"),
                        text(g, "stageName"), text(g, "topicName"), text(g, "sourceUrl"), sections, tasks));
            }
            List<Chunker.Faq> faqs = new ArrayList<>();
            for (JsonNode f : root.path("faqs")) {
                List<String> answers = new ArrayList<>();
                for (JsonNode a : f.path("answers")) {
                    answers.add(text(a, "content"));
                }
                faqs.add(new Chunker.Faq(f.path("id").asLong(), text(f, "question"), text(f, "answer"), answers));
            }
            return new LiveKbSnapshot(root.path("fetchedAt").asText(), List.copyOf(guides), List.copyOf(faqs));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Guides (by id), then FAQ entries (by id) that have an answer, as chunked documents. */
    public List<Chunker.Document> documents() {
        List<Chunker.Document> documents = new ArrayList<>();
        guides.stream().sorted((a, b) -> Long.compare(a.id(), b.id())).map(Chunker::guide).forEach(documents::add);
        faqs.stream().sorted((a, b) -> Long.compare(a.id(), b.id())).map(Chunker::faq)
                .filter(d -> d != null).forEach(documents::add);
        return documents;
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return value.isNull() || value.isMissingNode() ? null : value.asText();
    }
}
