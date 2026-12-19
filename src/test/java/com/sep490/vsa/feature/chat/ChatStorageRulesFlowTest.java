package com.sep490.vsa.feature.chat;

import com.sep490.vsa.common.exception.ApiException;
import com.sep490.vsa.common.security.AppUserPrincipal;
import com.sep490.vsa.feature.chat.ChatDtos.EditRequest;
import com.sep490.vsa.feature.chat.notify.NotifyRepository;
import com.sep490.vsa.feature.moderation.ImageModerator;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.dao.DataAccessException;
import org.springframework.test.context.ActiveProfiles;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * What the database itself keeps after V44 (block K10), against MySQL: the two sides of a conversation
 * ({@code low_*} / {@code high_*} of {@code chat_conversations}, their CHECKs and the defaults by starter), the JSON
 * {@code edits} and {@code reactions} of a message (their CHECKs), one reaction per member, reactions and edits at
 * the same moment (the conversation row lock), and that every write of one member's side leaves the other side alone,
 * for a member on the low side and one on the high side.
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:mysql://localhost:3306/asvsj_test?createDatabaseIfNotExist=true&useUnicode=true&characterEncoding=utf8&connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true",
        "app.media.local-dir=target/test-uploads",
        "app.moderation.retry-initial-delay-ms=3600000",
        "app.places.osm.enabled=false"              // ASVSJ places only: no calls to OpenStreetMap from the tests
})
@AutoConfigureMockMvc
@ActiveProfiles("local")
class ChatStorageRulesFlowTest extends ChatTestBase {

    private static final String THUMBS_UP = "👍";
    private static final String HEART = "❤️";
    private static final List<String> SIDE_COLUMNS = List.of("state", "last_read_id", "cleared_id",
            "notified_up_to_id", "emailed_at", "pushed_at", "updated_at");

    @MockBean
    private ImageModerator moderator;
    @Autowired
    private ChatService chats;
    @Autowired
    private ChatRepository repository;
    @Autowired
    private NotifyRepository notify;

    // ---------------------------------------------------------------- the two sides

    @Test
    void aSideTakesOnlyTheThreeStatesAndDefaultsByItsStarter() {
        long low = user("Thấp");
        long high = user("Cao");
        assertThat(low).isLessThan(high);

        // an INSERT that names no state (the code before K10, hand-made test rows): the starter's side ACCEPTED
        long byLow = insertConversation(low, high, low);
        assertThat(states(byLow)).isEqualTo("ACCEPTED REQUEST");
        jdbc.update("DELETE FROM chat_conversations WHERE id = ?", byLow);
        long byHigh = insertConversation(low, high, high);
        assertThat(states(byHigh)).isEqualTo("REQUEST ACCEPTED");
        assertThat(jdbc.queryForObject("""
                SELECT CONCAT_WS(' ', low_last_read_id, low_cleared_id, low_notified_up_to_id, high_last_read_id,
                                 high_cleared_id, high_notified_up_to_id, low_emailed_at IS NULL, high_pushed_at IS NULL,
                                 low_updated_at IS NOT NULL)
                FROM chat_conversations WHERE id = ?""", String.class, byHigh)).isEqualTo("0 0 0 0 0 0 1 1 1");

        for (String state : List.of("REQUEST", "ACCEPTED", "DECLINED")) {
            jdbc.update("UPDATE chat_conversations SET low_state = ?, high_state = ? WHERE id = ?", state, state, byHigh);
            assertThat(states(byHigh)).isEqualTo(state + " " + state);
        }
        refused("ck_chat_low_state", "UPDATE chat_conversations SET low_state = 'BLOCKED' WHERE id = ?", byHigh);
        refused("ck_chat_high_state", "UPDATE chat_conversations SET high_state = 'WAITING' WHERE id = ?", byHigh);
        refused("ck_chat_low_state", "UPDATE chat_conversations SET low_state = '' WHERE id = ?", byHigh);
    }

    @Test
    void theHigherIdMemberStartingMakesTheLowSideTheRequest() throws Exception {
        long low = user("Thấp");
        long high = user("Cao");
        long conversation = request(high, low, "Chào bạn, mình là Cao");

        assertThat(states(conversation)).isEqualTo("REQUEST ACCEPTED");
        assertThat(jdbc.queryForObject("SELECT started_by FROM chat_conversations WHERE id = ?", Long.class,
                conversation)).isEqualTo(high);
        mvc.perform(get(API).param("box", "REQUESTS").session(session(low))).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].id").value((int) conversation))
                .andExpect(jsonPath("$.data.items[0].state").value("REQUEST"))
                .andExpect(jsonPath("$.data.counts.requests").value(1));
        mvc.perform(get(API).session(session(high))).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].id").value((int) conversation))
                .andExpect(jsonPath("$.data.items[0].state").value("ACCEPTED"));
        mvc.perform(get(API).param("box", "REQUESTS").session(session(high)))
                .andExpect(jsonPath("$.data.counts.requests").value(0));

        accept(low, conversation);
        assertThat(states(conversation)).isEqualTo("ACCEPTED ACCEPTED");
        mvc.perform(get(API).session(session(low))).andExpect(jsonPath("$.data.items[0].id").value((int) conversation));
    }

    @Test
    void eachWriteOfALowSideLeavesTheHighSideAlone() throws Exception {
        checkSideIsolation(true);
    }

    @Test
    void eachWriteOfAHighSideLeavesTheLowSideAlone() throws Exception {
        checkSideIsolation(false);
    }

    /** setState, markRead, clear, markEmailed and claimPush of one member change only that member's side. */
    private void checkSideIsolation(boolean memberIsLow) throws Exception {
        long low = user("Thấp");
        long high = user("Cao");
        long conversation = accepted(low, high);
        sendPlain(high, conversation, "Tin của Cao").andExpect(status().isOk());
        long newest = id(sendPlain(low, conversation, "Tin của Thấp"), "$.data.message.id");
        long member = memberIsLow ? low : high;
        long other = memberIsLow ? high : low;
        String mySide = memberIsLow ? "low" : "high";
        String otherSide = memberIsLow ? "high" : "low";
        Map<String, Object> otherBefore = side(conversation, otherSide);
        Instant now = Instant.now().minus(Duration.ofHours(1));

        repository.setState(conversation, member, "DECLINED", now);
        repository.markRead(conversation, member, newest);
        repository.markRead(conversation, member, 1);           // never back
        repository.clear(conversation, member, now);
        notify.markEmailed(conversation, member, newest, now);
        notify.markEmailed(conversation, member, 1, now);        // never back
        assertThat(notify.claimPush(conversation, member, now, now.minusSeconds(30))).isTrue();
        assertThat(notify.claimPush(conversation, member, now.plusSeconds(5), now.minusSeconds(25))).isFalse();

        Map<String, Object> mine = side(conversation, mySide);
        assertThat(mine.get("state")).isEqualTo("DECLINED");
        assertThat(mine.get("last_read_id")).isEqualTo(newest);
        assertThat(mine.get("cleared_id")).isEqualTo(newest);
        assertThat(mine.get("notified_up_to_id")).isEqualTo(newest);
        assertThat(mine.get("emailed_at")).isNotNull();
        assertThat(mine.get("pushed_at")).isNotNull();
        assertThat(repository.member(conversation, member)).hasValueSatisfying(row -> {
            assertThat(row.state()).isEqualTo("DECLINED");
            assertThat(row.lastReadId()).isEqualTo(newest);
            assertThat(row.clearedId()).isEqualTo(newest);
        });
        assertThat(side(conversation, otherSide)).isEqualTo(otherBefore);

        // the other member's push turn is their own; someone outside the conversation has none
        assertThat(notify.claimPush(conversation, other, now.plusSeconds(5), now.minusSeconds(25))).isTrue();
        long outsider = user("Người ngoài");
        assertThat(notify.claimPush(conversation, outsider, now.plusSeconds(10), now)).isFalse();
        assertThat(repository.member(conversation, outsider)).isEmpty();
        assertThat(side(conversation, mySide).get("pushed_at")).isEqualTo(mine.get("pushed_at"));
    }

    // ---------------------------------------------------------------- edits

    @Test
    void editsMustBeAListOfWholeVersions() throws Exception {
        long message = plainMessage();
        String sql = "UPDATE chat_messages SET edits = CAST(? AS JSON) WHERE id = ?";

        refused("ck_chat_message_edits", sql, json.writeValueAsString(version("Bản cũ", "2026-12-11T10:00:00Z")),
                message);                                                       // an object, not a list
        Map<String, Object> missing = version("Bản cũ", "2026-12-11T10:00:00Z");
        missing.remove("frankingTag");
        refused("ck_chat_message_edits", sql, json.writeValueAsString(List.of(missing)), message);
        Map<String, Object> extra = version("Bản cũ", "2026-12-11T10:00:00Z");
        extra.put("senderKeyId", 1);
        refused("ck_chat_message_edits", sql, json.writeValueAsString(List.of(extra)), message);
        Map<String, Object> number = version("Bản cũ", "2026-12-11T10:00:00Z");
        number.put("content", 42);
        refused("ck_chat_message_edits", sql, json.writeValueAsString(List.of(number)), message);
        refused("ck_chat_message_edits", sql,
                json.writeValueAsString(List.of(version("ệ".repeat(2001), "2026-12-11T10:00:00Z"))), message);
        for (String at : List.of("2026-12-11 10:00:00", "2026-12-11T10:00:00", "x2026-12-11T10:00:00Zjunk",
                "2026-12-11T10:00:00.123Z")) {
            refused("ck_chat_message_edits", sql, json.writeValueAsString(List.of(version("Bản cũ", at))), message);
        }
        Map<String, Object> longIv = version(null, "2026-12-11T10:00:00Z");
        longIv.put("iv", "a".repeat(33));
        refused("ck_chat_message_edits", sql, json.writeValueAsString(List.of(longIv)), message);
        Map<String, Object> longTag = version(null, "2026-12-11T10:00:00Z");
        longTag.put("frankingTag", "f".repeat(65));
        refused("ck_chat_message_edits", sql, json.writeValueAsString(List.of(longTag)), message);

        // accepted: 2,000 characters of 4 bytes each, an encrypted version, an empty list
        Map<String, Object> sealed = version(null, "2026-12-11T10:01:00Z");
        sealed.put("ciphertext", "Q".repeat(44000));
        sealed.put("iv", "a".repeat(32));
        sealed.put("frankingTag", "f".repeat(64));
        assertThat(jdbc.update(sql, json.writeValueAsString(List.of(version("😀".repeat(2000), "2026-12-11T10:00:00Z"),
                sealed)), message)).isEqualTo(1);
        assertThat(repository.countEdits(message)).isEqualTo(2);
        assertThat(jdbc.update(sql, "[]", message)).isEqualTo(1);
        assertThat(repository.countEdits(message)).isZero();
        assertThat(repository.countEdits(-1)).isZero();
    }

    @Test
    void editsAtTheSameMomentStopAtTheLimit() throws Exception {
        long a = user("An");
        long b = user("Bình");
        long conversation = accepted(a, b);
        long message = id(sendPlain(a, conversation, "Hẹn 7 giờ"), "$.data.message.id");
        int tries = ChatService.EDIT_MAX + 1;
        List<Callable<Object>> edits = new ArrayList<>();
        for (int i = 0; i < tries; i++) {
            String text = "Hẹn " + (8 + i) + " giờ";
            edits.add(() -> chats.edit(principal(a), conversation, message, new EditRequest(text, null)));
        }

        List<Object> results = together(edits);

        assertThat(results.stream().filter(r -> r instanceof ChatDtos.Message)).hasSize(ChatService.EDIT_MAX);
        assertThat(results.stream().filter(r -> r instanceof ApiException e
                && ChatService.EDIT_LIMIT.equals(e.getMessage()))).hasSize(1);
        assertThat(repository.countEdits(message)).isEqualTo(ChatService.EDIT_MAX);
        // the first version is the message as sent; every version is a different text
        assertThat(jdbc.queryForObject("SELECT JSON_UNQUOTE(JSON_EXTRACT(edits, '$[0].content')) FROM chat_messages"
                + " WHERE id = ?", String.class, message)).isEqualTo("Hẹn 7 giờ");
        assertThat(count("""
                SELECT COUNT(DISTINCT j.content) FROM chat_messages m,
                    JSON_TABLE(m.edits, '$[*]' COLUMNS (content VARCHAR(2000) PATH '$.content')) j WHERE m.id = ?""",
                message)).isEqualTo(ChatService.EDIT_MAX);
    }

    // ---------------------------------------------------------------- reactions

    @Test
    void reactionsMustBeOneShortTextPerMemberId() throws Exception {
        long message = plainMessage();
        String sql = "UPDATE chat_messages SET reactions = CAST(? AS JSON) WHERE id = ?";

        for (String bad : List.of("{\"abc\": \"👍\"}", "{\"0\": \"👍\"}", "{\"012\": \"👍\"}", "{\"12abc\": \"👍\"}",
                "{\"101\": 1}", "{\"101\": \"\"}", "{\"101\": \"" + "a".repeat(17) + "\"}", "[\"👍\"]",
                "{\"101\": null}", "\"👍\"")) {
            refused("ck_chat_message_reactions", sql, bad, message);
        }
        assertThat(jdbc.update(sql, "{\"101\": \"" + HEART + "\", \"9223372036854775807\": \""
                + "👍".repeat(16) + "\"}", message)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT HEX(JSON_UNQUOTE(JSON_EXTRACT(reactions, '$.\"101\"'))) FROM chat_messages"
                + " WHERE id = ?", String.class, message)).isEqualTo("E29DA4EFB88F");
        assertThat(jdbc.update("UPDATE chat_messages SET reactions = NULL WHERE id = ?", message)).isEqualTo(1);
    }

    @Test
    void aMemberHasOneReactionAndTheLastOneTakenBackLeavesNothing() throws Exception {
        long a = user("An");
        long b = user("Bình");
        long conversation = accepted(a, b);
        long message = id(sendPlain(a, conversation, "Mình đỗ rồi!"), "$.data.message.id");
        String url = API + "/" + conversation + "/messages/" + message + "/reaction";

        call(put(url), b, Map.of("emoji", THUMBS_UP)).andExpect(status().isOk());
        call(put(url), b, Map.of("emoji", HEART)).andExpect(status().isOk());
        assertThat(reactions(message)).isEqualTo("{\"" + b + "\": \"" + HEART + "\"}");
        call(put(url), a, Map.of("emoji", THUMBS_UP)).andExpect(status().isOk());
        assertThat(count("SELECT JSON_LENGTH(reactions) FROM chat_messages WHERE id = ?", message)).isEqualTo(2);
        assertThat(repository.reactionsOf(List.of(message)).get(message))
                .extracting(ChatRepository.ReactionRow::userId, ChatRepository.ReactionRow::emoji)
                .containsExactly(org.assertj.core.groups.Tuple.tuple(a, THUMBS_UP),
                        org.assertj.core.groups.Tuple.tuple(b, HEART));

        mvc.perform(withCsrf(delete(url), b)).andExpect(status().isOk());
        assertThat(repository.removeReaction(message, b)).isZero();     // already gone: nothing changes
        assertThat(reactions(message)).isEqualTo("{\"" + a + "\": \"" + THUMBS_UP + "\"}");
        assertThat(repository.removeReaction(message, a)).isEqualTo(1);
        assertThat(reactions(message)).isNull();
        assertThat(repository.removeReaction(message, a)).isZero();
        assertThat(repository.reactionsOf(List.of(message))).isEmpty();
    }

    @Test
    void reactionsAtTheSameMomentAreAllKept() throws Exception {
        for (int round = 0; round < 3; round++) {
            long a = user("An");
            long b = user("Bình");
            long conversation = accepted(a, b);
            long message = id(sendPlain(a, conversation, "Tin số " + round), "$.data.message.id");

            List<Object> results = together(List.of(
                    () -> chats.react(principal(a), conversation, message, THUMBS_UP),
                    () -> chats.react(principal(b), conversation, message, HEART)));

            assertThat(results).allMatch(r -> r instanceof ChatDtos.Message);
            assertThat(jdbc.queryForObject("""
                    SELECT CONCAT_WS(' ', JSON_UNQUOTE(JSON_EXTRACT(reactions, CONCAT('$."', ?, '"'))),
                                          JSON_UNQUOTE(JSON_EXTRACT(reactions, CONCAT('$."', ?, '"'))))
                    FROM chat_messages WHERE id = ?""", String.class, a, b, message))
                    .isEqualTo(THUMBS_UP + " " + HEART);
        }
    }

    // ---------------------------------------------------------------- helpers

    private long insertConversation(long low, long high, long starter) {
        jdbc.update("INSERT INTO chat_conversations (user_low_id, user_high_id, started_by) VALUES (?, ?, ?)",
                low, high, starter);
        return jdbc.queryForObject("SELECT id FROM chat_conversations WHERE user_low_id = ? AND user_high_id = ?",
                Long.class, low, high);
    }

    /** A plain message written with SQL, in a conversation of two fresh members. */
    private long plainMessage() {
        long a = user("An");
        long b = user("Bình");
        long conversation = insertConversation(a, b, a);
        jdbc.update("INSERT INTO chat_messages (conversation_id, sender_id, content) VALUES (?, ?, 'Chào')",
                conversation, a);
        return jdbc.queryForObject("SELECT MAX(id) FROM chat_messages WHERE conversation_id = ?", Long.class,
                conversation);
    }

    private String states(long conversation) {
        return jdbc.queryForObject("SELECT CONCAT(low_state, ' ', high_state) FROM chat_conversations WHERE id = ?",
                String.class, conversation);
    }

    /** The seven columns of one side ("low" / "high"), by their names without the side. */
    private Map<String, Object> side(long conversation, String side) {
        Map<String, Object> row = jdbc.queryForMap("SELECT " + String.join(", ",
                SIDE_COLUMNS.stream().map(c -> side + "_" + c).toList())
                + " FROM chat_conversations WHERE id = ?", conversation);
        Map<String, Object> values = new LinkedHashMap<>();
        SIDE_COLUMNS.forEach(c -> values.put(c, row.get(side + "_" + c)));
        return values;
    }

    private String reactions(long message) {
        return jdbc.queryForObject("SELECT CAST(reactions AS CHAR) FROM chat_messages WHERE id = ?", String.class,
                message);
    }

    /** An earlier version with every key, plain ({@code content}) or empty. */
    private static Map<String, Object> version(String content, String replacedAt) {
        Map<String, Object> version = new LinkedHashMap<>();
        version.put("content", content);
        version.put("ciphertext", null);
        version.put("iv", null);
        version.put("frankingTag", null);
        version.put("replacedAt", replacedAt);
        return version;
    }

    private void refused(String constraint, String sql, Object... args) {
        assertThatThrownBy(() -> jdbc.update(sql, args)).as(constraint + " for " + args[0])
                .isInstanceOf(DataAccessException.class).hasMessageContaining(constraint);
    }

    private static AppUserPrincipal principal(long userId) {
        return new AppUserPrincipal(userId, "u" + userId + "@test.local", "Chat Test", "USER", "/");
    }

    /** Runs the calls at the same moment; each result is the call's value or the exception it threw. */
    private static List<Object> together(List<Callable<Object>> calls) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(calls.size());
        try {
            CountDownLatch start = new CountDownLatch(1);
            List<Future<Object>> futures = new ArrayList<>();
            for (Callable<Object> call : calls) {
                futures.add(pool.submit(() -> {
                    start.await();
                    try {
                        return call.call();
                    } catch (Exception e) {
                        return e;
                    }
                }));
            }
            start.countDown();
            List<Object> results = new ArrayList<>();
            for (Future<Object> future : futures) {
                results.add(future.get(30, TimeUnit.SECONDS));
            }
            return results;
        } finally {
            pool.shutdownNow();
        }
    }
}
