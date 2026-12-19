package com.sep490.vsa.feature.assistant;

import java.time.Instant;
import java.util.List;

/** Requests and answers of Trợ lý Senpai ({@code /api/me/assistant/**}); shapes in docs/assistant/assistant-design.md §6. */
public final class AssistantDtos {

    private AssistantDtos() {
    }

    /** {@code conversationId} null = a new conversation. */
    public record AskRequest(Long conversationId, String question) {
    }

    /** 1 = useful, -1 = not useful, 0 = no opinion any more. */
    public record FeedbackRequest(Integer value) {
    }

    /** Optional part "request" of {@code POST /documents}. */
    public record DocumentRequest(Long conversationId) {
    }

    public record Limits(int questionsPerDay, int questionsLeft, int documentsPerDay, int documentsLeft) {
    }

    public record ConversationSummary(long id, String title, Instant updatedAt) {
    }

    public record Overview(boolean aiEnabled, boolean documentsEnabled, Limits limits, int keepDays,
                           List<String> suggestions, List<ConversationSummary> conversations) {
    }

    public record ConversationPage(List<ConversationSummary> items, int page, boolean hasMore) {
    }

    /** A source shown under an answer; {@code n} is the number of its {@code [n]} markers in the text. */
    public record Citation(int n, String title, String heading, String sourceType, String link, String sourceUrl) {
    }

    /** What {@code assistant_messages.citations} keeps: a {@link Citation} plus the passage and document ids. */
    public record StoredCitation(int n, Long chunkId, Long documentId, String sourceType, String title, String heading,
                                 String link, String sourceUrl) {

        Citation view() {
            return new Citation(n, title, heading, sourceType, link, sourceUrl);
        }
    }

    /**
     * One entry of {@code assistant_messages.retrieval}: every passage found, cited or not. {@code cosine} and
     * {@code coverage} (3 decimals; null when not worked out, and in rows stored before 17/12/2026) tell afterwards
     * which threshold made the search sure ({@code app.assistant.retrieval.*}).
     */
    public record RetrievalHit(long chunkId, double score, Integer vectorRank, Integer keywordRank, Double cosine,
                               Double coverage) {
    }

    public record Deadline(String date, String what) {
    }

    public record Amount(String amount, String what) {
    }

    /** What the assistant read from the photos of a letter (Vietnamese, but {@code originalText}). */
    public record Document(String docType, String sender, String summary, List<Deadline> deadlines,
                           List<Amount> amounts, List<String> actions, String translation, String originalText,
                           String urgency, List<Citation> related) {
    }

    /**
     * One message of a conversation. {@code role} USER | ASSISTANT, {@code kind} TEXT | DOCUMENT, {@code answerType}
     * (ASSISTANT only) ANSWERED | NOT_FOUND | REFUSED | BUSY | ERROR, {@code feedback} 1 | -1 | null. {@code text} is
     * plain text: lines, "- " bullets and {@code [n]} markers. {@code id} is null in a Moderator's preview.
     */
    public record Message(Long id, String role, String kind, String text, String answerType, boolean emergency,
                          List<Citation> citations, List<String> followUps, Document document, Integer feedback,
                          Instant createdAt) {
    }

    public record Conversation(long id, String title, List<Message> messages) {
    }

    public record AskResult(long conversationId, String title, Message question, Message answer, Limits limits) {
    }

    public record FeedbackResult(Integer feedback) {
    }
}
