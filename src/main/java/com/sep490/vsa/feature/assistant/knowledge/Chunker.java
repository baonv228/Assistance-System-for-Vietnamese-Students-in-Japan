package com.sep490.vsa.feature.assistant.knowledge;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Cuts the knowledge sources into the passages the assistant retrieves (no Spring, no database: the evaluation uses it
 * on a snapshot of the live site).
 * <ul>
 *   <li>Guide: an opening passage when it has a summary (summary + stage and topic), one passage per section (heading =
 *       section heading) and one for the preparation checklist when the guide shows it.</li>
 *   <li>FAQ entry: heading = the question, content = the question, the answer and the answers kept in faq_sources
 *       (oldest first, as the FAQ page shows them). An entry without any answer text is left out.</li>
 *   <li>MANUAL document: paragraphs grouped under the last heading line before them.</li>
 * </ul>
 * A text longer than {@link #SPLIT_ABOVE} characters is split at paragraphs into pieces of at most {@link #PIECE_MAX}
 * characters, each new piece starting with the last paragraph of the one before (overlap); a paragraph longer than
 * that is split at sentences, then at spaces.
 */
public final class Chunker {

    /** Longer passages are split. */
    public static final int SPLIT_ABOVE = 1_500;
    /** Largest piece of a split passage (and of a MANUAL group). */
    public static final int PIECE_MAX = 1_200;
    /** A MANUAL line this short, without closing punctuation, is a heading. */
    static final int HEADING_MAX = 80;

    private static final Pattern PARAGRAPHS = Pattern.compile("\\n\\s*\\n");
    private static final Pattern LINES = Pattern.compile("\\r?\\n");
    private static final Pattern SENTENCE_END = Pattern.compile("(?<=[.!?。！？])\\s+|(?<=[。！？])");
    private static final Pattern MARKDOWN_HEADING = Pattern.compile("^#{1,6}\\s+");

    private Chunker() {
    }

    // ---------------------------------------------------------------- sources

    /** A published guide as its public page shows it. */
    public record Guide(long id, String title, String summary, String stageName, String topicName, String sourceUrl,
                        List<Section> sections, List<Task> checklist) {
    }

    public record Section(String heading, String content) {
    }

    public record Task(String title, String notes) {
    }

    /** A published FAQ entry; {@code answers} = the contents kept in faq_sources, oldest first. */
    public record Faq(long id, String question, String answer, List<String> answers) {
    }

    /** A Moderator's document (kb_documents MANUAL). */
    public record Manual(long id, String title, String sourceUrl, String body) {
    }

    // ---------------------------------------------------------------- results

    /**
     * One document with its passages. {@code sourceId} = guide / FAQ id, or the kb_documents id of a MANUAL document.
     * {@code contentHash} changes when anything the index keeps changes (title, link, source, any passage).
     */
    public record Document(String sourceType, long sourceId, String title, String link, String sourceUrl,
                           List<Chunk> chunks, String contentHash) {
    }

    /**
     * @param contentHash hash of what is embedded (title, heading and content): a new hash means a new vector
     * @param dedupeKey   hash of the content alone: equal keys = the same passage, indexed once
     */
    public record Chunk(int chunkNo, String heading, String content, String contentHash, String dedupeKey) {
    }

    // ---------------------------------------------------------------- chunking

    public static Document guide(Guide guide) {
        String title = clean(guide.title());
        List<Piece> pieces = new ArrayList<>();
        String summary = clean(guide.summary());
        if (!summary.isEmpty()) {
            StringBuilder opening = new StringBuilder(summary);
            String stage = clean(guide.stageName());
            String topic = clean(guide.topicName());
            if (!stage.isEmpty() || !topic.isEmpty()) {
                opening.append("\n");
                if (!stage.isEmpty()) {
                    opening.append("Giai đoạn: ").append(stage);
                }
                if (!topic.isEmpty()) {
                    opening.append(stage.isEmpty() ? "" : " · ").append("Chủ đề: ").append(topic);
                }
            }
            pieces.add(new Piece("Giới thiệu", opening.toString()));
        }
        for (Section section : guide.sections() == null ? List.<Section>of() : guide.sections()) {
            String content = clean(section.content());
            if (content.isEmpty()) {
                continue;
            }
            String heading = blankToNull(section.heading());
            for (String part : split(content)) {
                pieces.add(new Piece(heading, part));
            }
        }
        List<Task> checklist = guide.checklist() == null ? List.of() : guide.checklist();
        if (!checklist.isEmpty()) {
            StringBuilder tasks = new StringBuilder();
            for (Task task : checklist) {
                String taskTitle = clean(task.title());
                if (taskTitle.isEmpty()) {
                    continue;
                }
                tasks.append(tasks.isEmpty() ? "" : "\n").append("- ").append(taskTitle);
                String notes = clean(task.notes());
                if (!notes.isEmpty()) {
                    tasks.append(": ").append(notes);
                }
            }
            for (String part : split(tasks.toString())) {
                pieces.add(new Piece("Việc cần chuẩn bị", part));
            }
        }
        return document("GUIDE", guide.id(), title, "/guides/" + guide.id(), blankToNull(guide.sourceUrl()), pieces);
    }

    /** Null when the entry has no answer text at all. */
    public static Document faq(Faq faq) {
        String question = clean(faq.question());
        StringBuilder answer = new StringBuilder();
        String main = clean(faq.answer());
        if (!main.isEmpty()) {
            answer.append(main);
        }
        for (String extra : faq.answers() == null ? List.<String>of() : faq.answers()) {
            String text = clean(extra);
            if (!text.isEmpty()) {
                answer.append(answer.isEmpty() ? "" : "\n\n").append(text);
            }
        }
        if (answer.isEmpty() || question.isEmpty()) {
            return null;
        }
        List<Piece> pieces = new ArrayList<>();
        List<String> parts = split(answer.toString());
        for (int i = 0; i < parts.size(); i++) {
            // The question leads the first piece; later pieces carry it through the heading (and the document title)
            pieces.add(new Piece(question, i == 0 ? question + "\n" + parts.get(i) : parts.get(i)));
        }
        return document("FAQ", faq.id(), question, "/qa?tab=faq&id=" + faq.id(), null, pieces);
    }

    /** Null when the body holds no text. */
    public static Document manual(Manual manual) {
        String body = manual.body() == null ? "" : manual.body().replace("\r\n", "\n").replace('\r', '\n');
        List<Piece> pieces = new ArrayList<>();
        String heading = null;
        StringBuilder group = new StringBuilder();
        for (String block : PARAGRAPHS.split(body)) {
            for (String paragraph : paragraphsOf(block)) {
                String line = clean(paragraph);
                if (line.isEmpty()) {
                    continue;
                }
                if (isHeading(line)) {
                    flushGroup(group, heading, pieces);
                    heading = MARKDOWN_HEADING.matcher(line).replaceFirst("").strip();
                    continue;
                }
                if (!group.isEmpty() && group.length() + 2 + line.length() > PIECE_MAX) {
                    flushGroup(group, heading, pieces);
                }
                if (line.length() > PIECE_MAX) {
                    for (String part : splitLong(line)) {
                        pieces.add(new Piece(heading, part));
                    }
                    continue;
                }
                group.append(group.isEmpty() ? "" : "\n\n").append(line);
            }
        }
        flushGroup(group, heading, pieces);
        if (pieces.isEmpty()) {
            return null;
        }
        return document("MANUAL", manual.id(), clean(manual.title()), null, blankToNull(manual.sourceUrl()), pieces);
    }

    /**
     * The text cut into pieces: itself when at most {@link #SPLIT_ABOVE} characters, else paragraphs packed into
     * pieces of at most {@link #PIECE_MAX}, each new piece repeating the last paragraph of the previous one.
     */
    public static List<String> split(String text) {
        String clean = clean(text);
        if (clean.isEmpty()) {
            return List.of();
        }
        if (clean.length() <= SPLIT_ABOVE) {
            return List.of(clean);
        }
        List<String> paragraphs = new ArrayList<>();
        for (String paragraph : clean.split("\\n+")) {
            String p = paragraph.strip();
            if (p.isEmpty()) {
                continue;
            }
            if (p.length() > PIECE_MAX) {
                paragraphs.addAll(splitLong(p));
            } else {
                paragraphs.add(p);
            }
        }
        List<String> pieces = new ArrayList<>();
        List<String> current = new ArrayList<>();
        int length = 0;
        int i = 0;
        while (i < paragraphs.size()) {
            String p = paragraphs.get(i);
            int added = (current.isEmpty() ? 0 : 1) + p.length();
            if (!current.isEmpty() && length + added > PIECE_MAX) {
                pieces.add(String.join("\n", current));
                String last = current.get(current.size() - 1);
                current = new ArrayList<>();
                length = 0;
                // Overlap: the last paragraph again, unless the piece was that paragraph alone (no progress otherwise)
                // or it would not leave room for the next one
                if (pieces.get(pieces.size() - 1).length() > last.length() && last.length() + 1 + p.length() <= PIECE_MAX) {
                    current.add(last);
                    length = last.length();
                }
                continue;
            }
            current.add(p);
            length += added;
            i++;
        }
        if (!current.isEmpty()) {
            pieces.add(String.join("\n", current));
        }
        return pieces;
    }

    /** A paragraph longer than {@link #PIECE_MAX}: whole sentences packed, a sentence too long cut at spaces. */
    static List<String> splitLong(String paragraph) {
        List<String> parts = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        for (String sentence : SENTENCE_END.split(paragraph)) {
            String s = sentence.strip();
            if (s.isEmpty()) {
                continue;
            }
            while (s.length() > PIECE_MAX) {
                int cut = s.lastIndexOf(' ', PIECE_MAX);
                if (cut < PIECE_MAX / 2) {
                    cut = PIECE_MAX;
                    if (Character.isHighSurrogate(s.charAt(cut - 1))) {
                        cut--;
                    }
                }
                if (!current.isEmpty()) {
                    parts.add(current.toString());
                    current.setLength(0);
                }
                parts.add(s.substring(0, cut).strip());
                s = s.substring(cut).strip();
            }
            if (!current.isEmpty() && current.length() + 1 + s.length() > PIECE_MAX) {
                parts.add(current.toString());
                current.setLength(0);
            }
            if (!s.isEmpty()) {
                current.append(current.isEmpty() ? "" : " ").append(s);
            }
        }
        if (!current.isEmpty()) {
            parts.add(current.toString());
        }
        return parts;
    }

    // ---------------------------------------------------------------- helpers

    private record Piece(String heading, String content) {
    }

    private static Document document(String type, long sourceId, String title, String link, String sourceUrl,
                                     List<Piece> pieces) {
        List<Chunk> chunks = new ArrayList<>();
        StringBuilder all = new StringBuilder(type).append('|').append(title).append('|')
                .append(link == null ? "" : link).append('|').append(sourceUrl == null ? "" : sourceUrl);
        for (int i = 0; i < pieces.size(); i++) {
            Piece piece = pieces.get(i);
            String heading = piece.heading() == null ? null : cut(piece.heading(), 300);
            String hash = KnowledgeText.sha256(KnowledgeText.normalize(title) + "\n"
                    + KnowledgeText.normalize(heading == null ? "" : heading) + "\n"
                    + KnowledgeText.normalize(piece.content()));
            chunks.add(new Chunk(i, heading, piece.content(), hash, KnowledgeText.dedupeKey(piece.content())));
            all.append('|').append(hash);
        }
        return new Document(type, sourceId, cut(title, 300), link, sourceUrl, List.copyOf(chunks),
                KnowledgeText.sha256(all.toString()));
    }

    /** The paragraphs of a block without a blank line: lines that look like headings stand alone. */
    private static List<String> paragraphsOf(String block) {
        List<String> out = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        for (String line : LINES.split(block)) {
            String l = line.strip();
            if (l.isEmpty()) {
                continue;
            }
            if (isHeading(l) || l.startsWith("- ") || l.startsWith("* ") || l.matches("^\\d+[.)]\\s.*")) {
                // Headings stand alone; list items keep their own line inside the paragraph
                if (isHeading(l)) {
                    if (!current.isEmpty()) {
                        out.add(current.toString());
                        current.setLength(0);
                    }
                    out.add(l);
                    continue;
                }
                current.append(current.isEmpty() ? "" : "\n").append(l);
                continue;
            }
            current.append(current.isEmpty() ? "" : "\n").append(l);
        }
        if (!current.isEmpty()) {
            out.add(current.toString());
        }
        return out;
    }

    /** "# Heading", or one short line without closing punctuation and not a list item. */
    static boolean isHeading(String line) {
        if (line.contains("\n")) {
            return false;
        }
        if (MARKDOWN_HEADING.matcher(line).find()) {
            return true;
        }
        if (line.length() > HEADING_MAX || line.startsWith("- ") || line.startsWith("* ")) {
            return false;
        }
        char last = line.charAt(line.length() - 1);
        return ".,;!?。、！？…)\"”".indexOf(last) < 0 && !line.matches("^\\d+[.)]\\s.*");
    }

    private static void flushGroup(StringBuilder group, String heading, List<Piece> pieces) {
        if (!group.isEmpty()) {
            pieces.add(new Piece(heading, group.toString()));
            group.setLength(0);
        }
    }

    /** Trimmed, Windows line ends and spaces at line ends dropped, at most two line breaks in a row. */
    static String clean(String text) {
        if (text == null) {
            return "";
        }
        String unix = text.replace("\r\n", "\n").replace('\r', '\n');
        return unix.replaceAll("[ \\t\\u00A0]+\\n", "\n").replaceAll("\\n{3,}", "\n\n").strip();
    }

    private static String blankToNull(String text) {
        String clean = clean(text);
        return clean.isEmpty() ? null : clean;
    }

    private static String cut(String text, int max) {
        if (text == null || text.length() <= max) {
            return text;
        }
        return text.substring(0, Character.isHighSurrogate(text.charAt(max - 1)) ? max - 1 : max);
    }
}
