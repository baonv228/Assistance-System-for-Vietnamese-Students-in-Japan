package com.sep490.vsa.feature.quest.dev;

import com.fasterxml.jackson.databind.JsonNode;
import com.sep490.vsa.feature.phrase.PhraseOfDayService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;

import java.sql.Date;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The test-only API with its flag on and a database of this machine (contract 5.9): clearing today's quests, the days
 * done before today, forced quests, and who may call it.
 */
class DevQuestsFlowTest extends DevApiTestSupport {

    private static final String DONE_DAYS_INVALID = "Số ngày đã xong phải là số nguyên từ 0 đến 365.";

    @Autowired
    private PhraseOfDayService phraseOfDayService;

    // ---------------------------------------------------------------- DELETE /api/dev/quests/today

    @Test
    void clearingTodayTakesBackTodaysPointsOnlyAndKeepsEverythingElse() throws Exception {
        LocalDate day = freshDay();
        isolateLibrary();
        List<Long> ids = phrases(2);
        long user = member();

        // Yesterday: FLASH_REVIEW only (target 2), both answered "Chưa thuộc": +1, and +1 for the whole day
        setJapanTime(day.minusDays(1), LocalTime.NOON);
        forceToday(user, "FLASH_REVIEW").andExpect(status().isOk());
        answer(user, ids.get(0), false);
        next();
        answer(user, ids.get(1), false);
        assertThat(pointsOf(user)).isEqualTo(2);

        // This morning: a line of 1 point bought with xu before K2 (COIN_EXCHANGE)
        setJapanTime(day, LocalTime.of(9, 0));
        jdbc.update("""
                INSERT INTO point_transactions (user_id, delta, reason, ref_type, ref_id, created_at)
                VALUES (?, 1, 'COIN_EXCHANGE', 'COIN', 123456789, ?)""", user, Timestamp.from(clock.instant()));
        jdbc.update("UPDATE users SET points = points + 1 WHERE id = ?", user);
        assertThat(pointsOf(user)).isEqualTo(3);

        // Noon: six days done before today, then today's three quests: the 7th day in a row
        setJapanTime(day, LocalTime.NOON);
        history(user, 6).andExpect(status().isOk());
        int pointsBefore = pointsOf(user);
        JsonNode set = data(forceToday(user, "FLASH_REVIEW", "REVIEW_LEARNING", "PHRASE_OF_DAY")
                .andExpect(status().isOk()));
        List<Long> oldIds = ids(set);
        long phraseOfDay = quest(set, "PHRASE_OF_DAY").path("phrase").path("id").asLong();
        answer(user, ids.get(0), true);
        next();
        answer(user, ids.get(1), true);
        next();
        JsonNode change = listen(user, phraseOfDay);
        assertThat(change.path("streakMilestone").path("days").asInt()).isEqualTo(7);
        assertThat(pointsOf(user)).isEqualTo(pointsBefore + 1 + 1 + 1 + 1 + 3);
        assertThat(questPointReasonsOn(user, day))
                .containsExactlyInAnyOrder("QUEST_DONE", "QUEST_DONE", "QUEST_DONE", "QUEST_DAY_DONE", "QUEST_STREAK");
        assertThat(rows("SELECT COUNT(*) FROM notifications WHERE user_id = ? AND type = 'QUEST_STREAK'", user))
                .isEqualTo(1);
        Map<Long, String> marks = marks(user);
        assertThat(rows("SELECT COALESCE(SUM(JSON_LENGTH(counted_phrase_ids)), 0) FROM user_daily_quests"
                + " WHERE user_id = ? AND quest_date = ?", user, Date.valueOf(day))).isEqualTo(5);

        var result = clearToday(user).andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.message").value("Đã xóa nhiệm vụ hôm nay."));
        JsonNode wallet = data(result);

        // Today's points are taken back to the point, nothing else; the answer keeps the old wallet shape
        assertThat(wallet.path("points").asInt()).isEqualTo(pointsBefore).isEqualTo(3);
        assertThat(wallet.path("coins").asInt()).isZero();
        assertThat(wallet.path("exchangedThisMonth").asInt()).isZero();
        assertThat(wallet.path("rate").asInt()).isZero();
        assertThat(pointsOf(user)).isEqualTo(pointsBefore);
        assertThat(bookOf(user)).isEqualTo(pointsBefore);
        assertThat(questPointReasonsOn(user, day)).isEmpty();
        // Yesterday's lines stay: its quest's QUEST_DONE, and its QUEST_DAY_DONE (whose day row the history call above
        // made again, so it is found by reason, not by its day)
        assertThat(questPointReasonsOn(user, day.minusDays(1))).containsExactly("QUEST_DONE");
        assertThat(rows("SELECT COUNT(*) FROM point_transactions WHERE user_id = ? AND reason = 'QUEST_DAY_DONE'", user))
                .isEqualTo(1);
        assertThat(rows("SELECT COUNT(*) FROM point_transactions WHERE user_id = ? AND reason = 'COIN_EXCHANGE'", user))
                .isEqualTo(1);
        // Today's quests, counted entries, day done and milestone notification are gone; other days stay
        assertThat(rows("SELECT COUNT(*) FROM user_daily_quests WHERE user_id = ? AND quest_date = ?", user,
                Date.valueOf(day))).isZero();

        assertThat(rows("SELECT COUNT(*) FROM user_daily_quests WHERE user_id = ? AND quest_date = ?", user,
                Date.valueOf(day.minusDays(1)))).isEqualTo(1);
        assertThat(doneDays(user)).containsOnlyKeys(day.minusDays(6), day.minusDays(5), day.minusDays(4),
                day.minusDays(3), day.minusDays(2), day.minusDays(1));
        assertThat(rows("SELECT COUNT(*) FROM notifications WHERE user_id = ? AND type = 'QUEST_STREAK'", user))
                .isZero();
        // Flash card marks are kept, and the phrase of the day is unchanged
        assertThat(marks(user)).isEqualTo(marks);
        assertThat(phraseOfDayService.phraseOf(day).orElseThrow().id()).isEqualTo(phraseOfDay);

        // The next GET today makes a new set, from nothing
        JsonNode fresh = today(user);
        assertThat(ids(fresh)).isNotEmpty().doesNotContainAnyElementsOf(oldIds);
        fresh.path("quests").forEach(q -> {
            assertThat(q.path("progress").asInt()).isZero();
            assertThat(q.path("completed").asBoolean()).isFalse();
        });
        assertThat(fresh.path("coinsToday").asInt()).isZero();
        assertThat(fresh.path("questPoints").path("thisMonth").asInt()).as("today's quest points gone")
                .isEqualTo(rows("""
                        SELECT COALESCE(SUM(delta), 0) FROM point_transactions WHERE user_id = ?
                        AND created_at >= ?""", user, Timestamp.from(day.withDayOfMonth(1).atStartOfDay(JAPAN).toInstant())));
        assertThat(fresh.path("bonus").path("completed").asBoolean()).isFalse();
        assertThat(fresh.path("streak").path("current").asInt()).isEqualTo(6);
        assertThat(fresh.path("streak").path("todayDone").asBoolean()).isFalse();
    }

    @Test
    void clearingADayWithoutQuestsChangesNothing() throws Exception {
        freshDay();
        long user = member();
        jdbc.update("UPDATE users SET points = 40 WHERE id = ?", user);

        JsonNode wallet = data(clearToday(user).andExpect(status().isOk()));

        assertThat(wallet.path("points").asInt()).isEqualTo(40);
        assertThat(wallet.path("coins").asInt()).isZero();
        assertThat(pointsOf(user)).isEqualTo(40);
        assertThat(rows("SELECT COUNT(*) FROM user_daily_quests WHERE user_id = ?", user)).isZero();
    }

    // ---------------------------------------------------------------- POST /api/dev/quests/history

    @Test
    void sixDaysDoneBeforeTodayThenTodayReachTheSevenDayMilestoneOnce() throws Exception {
        LocalDate day = freshDay();
        isolateLibrary();
        List<Long> ids = phrases(2);
        long user = member();

        var result = history(user, 6).andExpect(status().isOk())
                .andExpect(jsonPath("$.message").value("Đã tạo 6 ngày đã xong liền trước hôm nay."));
        JsonNode history = data(result);

        assertThat(history.path("doneDays").asInt()).isEqualTo(6);
        assertThat(history.path("streak").asInt()).isEqualTo(6);
        Map<LocalDate, Integer> expected = new TreeMap<>();
        for (int streak = 1; streak <= 6; streak++) {
            expected.put(day.minusDays(7 - streak), streak);       // oldest day 1, yesterday 6
        }
        assertThat(doneDays(user)).isEqualTo(expected);
        Timestamp noon = Timestamp.from(day.minusDays(6).atTime(LocalTime.NOON).atZone(JAPAN).toInstant());
        assertThat(jdbc.queryForObject("SELECT all_done_at FROM user_quest_days WHERE user_id = ? AND quest_date = ?",
                Timestamp.class, user, Date.valueOf(day.minusDays(6)))).isEqualTo(noon);
        assertThat(rows("SELECT COUNT(*) FROM point_transactions WHERE user_id = ?", user)).isZero();
        assertThat(rows("SELECT COUNT(*) FROM user_daily_quests WHERE user_id = ?", user)).isZero();
        assertThat(pointsOf(user)).isZero();
        JsonNode before = today(user);
        assertThat(before.path("streak").path("current").asInt()).isEqualTo(6);
        assertThat(before.path("streak").path("best").asInt()).isEqualTo(6);
        List<Boolean> recent = new ArrayList<>();
        before.path("recentDays").forEach(d -> recent.add(d.path("done").asBoolean()));
        assertThat(recent).containsExactly(true, true, true, true, true, true, false);

        forceToday(user, "FLASH_REVIEW").andExpect(status().isOk());
        answer(user, ids.get(0), true);
        next();
        JsonNode change = answer(user, ids.get(1), true).path("quests");

        assertThat(change.path("bonusJustCompleted").asBoolean()).isTrue();
        assertThat(change.path("streak").path("current").asInt()).isEqualTo(7);
        assertThat(change.path("streakMilestone").path("days").asInt()).isEqualTo(7);
        assertThat(change.path("streakMilestone").path("points").asInt()).isEqualTo(3);
        assertThat(change.path("pointsAwarded").asInt()).isEqualTo(1 + 1 + 3);
        assertThat(pointsOf(user)).isEqualTo(5);

        // Answering again on the day done pays nothing more
        next();
        answer(user, ids.get(0), false);
        assertThat(pointsOf(user)).isEqualTo(5);
        assertThat(rows("SELECT COUNT(*) FROM point_transactions WHERE user_id = ? AND reason = 'QUEST_STREAK'", user))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT delta FROM point_transactions WHERE user_id = ? AND reason = 'QUEST_STREAK'",
                Integer.class, user)).isEqualTo(3);
        assertThat(jdbc.queryForList("SELECT content FROM notifications WHERE user_id = ? AND type = 'QUEST_STREAK'",
                String.class, user)).containsExactly("Bạn đã học 7 ngày liên tiếp. +3 điểm.");
        JsonNode after = today(user);
        assertThat(after.path("streak").path("current").asInt()).isEqualTo(7);
        assertThat(after.path("streak").path("best").asInt()).isEqualTo(7);
        assertThat(after.path("streak").path("todayDone").asBoolean()).isTrue();
    }

    @Test
    void zeroDoneDaysRemovesTheDaysBeforeTodayAndKeepsToday() throws Exception {
        LocalDate day = freshDay();
        isolateLibrary();
        long only = phrases(1).get(0);
        long user = member();
        jdbc.update("INSERT INTO user_quest_days (user_id, quest_date, all_done_at, streak) VALUES (?, ?, ?, 9)", user,
                Date.valueOf(day.minusDays(40)), Timestamp.from(day.minusDays(40).atStartOfDay(JAPAN).toInstant()));

        assertThat(data(history(user, 3).andExpect(status().isOk())).path("streak").asInt()).isEqualTo(3);
        assertThat(doneDays(user)).hasSize(3).doesNotContainKey(day.minusDays(40));

        var result = history(user, 0).andExpect(status().isOk())
                .andExpect(jsonPath("$.message").value("Đã xóa các ngày trước hôm nay."));
        assertThat(data(result).path("doneDays").asInt()).isZero();
        assertThat(data(result).path("streak").asInt()).isZero();
        assertThat(doneDays(user)).isEmpty();
        assertThat(today(user).path("streak").path("current").asInt()).isZero();

        // A day done already keeps its row and streak: the call is meant before today's quests are done
        history(user, 6).andExpect(status().isOk());
        clearToday(user).andExpect(status().isOk());
        forceToday(user, "FLASH_REVIEW").andExpect(status().isOk());
        assertThat(answer(user, only, true).path("quests").path("streakMilestone").path("days").asInt()).isEqualTo(7);
        JsonNode cleared = data(history(user, 0).andExpect(status().isOk()));
        assertThat(cleared.path("streak").asInt()).isEqualTo(7);
        assertThat(doneDays(user)).containsExactlyEntriesOf(Map.of(day, 7));

        // Clearing today as well: the streak starts again at 1, without a milestone
        clearToday(user).andExpect(status().isOk());
        assertThat(today(user).path("streak").path("current").asInt()).isZero();
        clearToday(user).andExpect(status().isOk());
        forceToday(user, "FLASH_REVIEW").andExpect(status().isOk());
        next();
        JsonNode again = answer(user, only, false).path("quests");
        assertThat(again.path("streak").path("current").asInt()).isEqualTo(1);
        assertThat(again.path("streakMilestone").isNull()).isTrue();
        assertThat(doneDays(user)).containsExactlyEntriesOf(Map.of(day, 1));
    }

    @Test
    void doneDaysOutside0To365OrNotAWholeNumberAreRefusedOnTheField() throws Exception {
        LocalDate day = freshDay();
        long user = member();
        history(user, 2).andExpect(status().isOk());

        for (String body : List.of("{\"doneDays\":-1}", "{\"doneDays\":366}", "{}", "{\"doneDays\":null}",
                "{\"doneDays\":\"6\"}", "{\"doneDays\":2.5}", "{\"doneDays\":true}", "{\"doneDays\":99999999999}",
                "[]", "6")) {
            history(user, body).andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.success").value(false))
                    .andExpect(jsonPath("$.message").value(DONE_DAYS_INVALID))
                    .andExpect(jsonPath("$.data.doneDays").value(DONE_DAYS_INVALID));
        }
        call(HttpMethod.POST, "/api/dev/quests/history", user, "USER", null)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.data.doneDays").value(DONE_DAYS_INVALID));
        // Nothing changed
        assertThat(doneDays(user)).containsOnlyKeys(day.minusDays(2), day.minusDays(1));

        assertThat(data(history(user, 365).andExpect(status().isOk())).path("streak").asInt()).isEqualTo(365);
        assertThat(doneDays(user)).hasSize(365).containsEntry(day.minusDays(365), 1).containsEntry(day.minusDays(1), 365);
    }

    // ---------------------------------------------------------------- PUT /api/dev/quests/today

    @Test
    void forcedCodesComeInTheOrderAskedWithTheFixedQuestFirst() throws Exception {
        LocalDate day = freshDay();
        isolateLibrary();
        String topic = topic("Thử ép nhiệm vụ");
        phrases(5, topic);
        long user = member();

        var result = forceToday(user, "FLASH_REVIEW", "TOPIC", "PHRASE_OF_DAY").andExpect(status().isOk())
                .andExpect(jsonPath("$.message").value("Đã đặt nhiệm vụ hôm nay."));
        JsonNode set = data(result);

        assertThat(codes(set)).containsExactly("FLASH_REVIEW", "TOPIC", "PHRASE_OF_DAY");
        assertThat(quest(set, "FLASH_REVIEW").path("target").asInt()).isEqualTo(5);
        assertThat(quest(set, "TOPIC").path("target").asInt()).isEqualTo(5);
        assertThat(quest(set, "TOPIC").path("action").path("group").asText()).isEqualTo(topic);
        assertThat(quest(set, "TOPIC").path("title").asText()).isEqualTo("Ôn 5 thẻ chủ đề “Thử ép nhiệm vụ”");
        assertThat(quest(set, "PHRASE_OF_DAY").path("phrase").isObject()).isTrue();
        // The same answer as GET /api/me/quests/today
        assertThat(set.path("date").asText()).isEqualTo(day.toString());
        assertThat(set.path("recentDays")).hasSize(7);
        assertThat(set.path("wallet").path("coins").asInt()).isZero();
        assertThat(today(user)).isEqualTo(set);

        JsonNode reordered = data(forceToday(user, "PHRASE_OF_DAY", "TOPIC", "FLASH_REVIEW")
                .andExpect(status().isOk()));
        assertThat(codes(reordered)).containsExactly("FLASH_REVIEW", "PHRASE_OF_DAY", "TOPIC");
        assertThat(ids(reordered)).doesNotContainAnyElementsOf(ids(set));

        assertThat(codes(data(forceToday(user, "TOPIC").andExpect(status().isOk())))).containsExactly("TOPIC");
    }

    @org.springframework.beans.factory.annotation.Autowired
    private com.sep490.vsa.feature.quest.QuestSettings questSettings;

    /**
     * The forced codes are made as for a Member without interests (the contract's "bỏ qua random"), so the mobile
     * app's tests of the quests never depend on what the sample account is interested in; only
     * {@code "followInterests": true} makes them follow the interests (QUEST_INTERESTS.md).
     */
    @Test
    void forcedCodesFollowTheInterestsOnlyWhenAsked() throws Exception {
        freshDay();
        isolateLibrary();
        String mine = topic("Sở thích ép");
        String other = topic("Nhiều thẻ hơn");
        phrases(5, mine);
        phrases(8, other);
        long user = member();
        String name = "Dev quan tâm " + java.util.UUID.randomUUID().toString().substring(0, 8);
        jdbc.update("INSERT INTO catalog_items (scope, name, is_other, sort_order, is_active) VALUES ('BLOG_TOPIC', ?, FALSE, 70, TRUE)", name);
        long topicId = jdbc.queryForObject("SELECT id FROM catalog_items WHERE scope = 'BLOG_TOPIC' AND name = ?", Long.class, name);
        Map<String, List<String>> before = new java.util.LinkedHashMap<>(questSettings.getInterest().getBlogTopics());
        Map<String, List<String>> mapping = new java.util.LinkedHashMap<>(before);
        mapping.put(name, List.of("topic:" + mine));
        questSettings.getInterest().setBlogTopics(mapping);
        try {
            jdbc.update("INSERT INTO interactions (user_id, topic_id, kind) VALUES (?, ?, 'INTEREST')", user, topicId);

            JsonNode plain = data(forceToday(user, "TOPIC").andExpect(status().isOk()));
            assertThat(quest(plain, "TOPIC").path("action").path("group").asText()).as("the most to learn")
                    .isEqualTo(other);
            assertThat(quest(plain, "TOPIC").get("reason").isNull()).isTrue();
            assertThat(plain.path("interests").path(0).path("name").asText()).as("interests still listed")
                    .isEqualTo(name);

            JsonNode following = data(call(HttpMethod.PUT, "/api/dev/quests/today", user, "USER",
                    "{\"codes\":[\"TOPIC\"],\"followInterests\":true}").andExpect(status().isOk()));
            assertThat(quest(following, "TOPIC").path("action").path("group").asText()).isEqualTo(mine);
            assertThat(quest(following, "TOPIC").path("reason").path("code").asText()).isEqualTo("INTEREST");

            for (String value : List.of("false", "\"true\"", "1", "null")) {
                JsonNode other2 = data(call(HttpMethod.PUT, "/api/dev/quests/today", user, "USER",
                        "{\"codes\":[\"TOPIC\"],\"followInterests\":" + value + "}").andExpect(status().isOk()));
                assertThat(quest(other2, "TOPIC").path("action").path("group").asText()).as(value).isEqualTo(other);
            }
        } finally {
            questSettings.getInterest().setBlogTopics(before);
            jdbc.update("DELETE FROM interactions WHERE topic_id = ? AND kind = 'INTEREST'", topicId);
            jdbc.update("DELETE FROM catalog_items WHERE scope = 'BLOG_TOPIC' AND id = ?", topicId);
        }
    }

    /** The ids of a quest's {@code phrases}, in order. */
    private static List<Long> phraseIds(JsonNode quest) {
        List<Long> ids = new ArrayList<>();
        quest.path("phrases").forEach(p -> ids.add(p.path("id").asLong()));
        return ids;
    }

    /**
     * The two quests of a day made since 30/11/2026 (QUEST_DAILY_DECK.md 5.3): by default their entries come from the
     * whole library, as for a Member without interests; with {@code "followInterests": true} from the Member's
     * interests first. The same set again for the same Member and day.
     */
    @Test
    void forcedFlashReviewAndListenPhrasesFollowTheInterestsOnlyWhenAsked() throws Exception {
        freshDay();
        isolateLibrary();
        String mine = topic("Sở thích bộ thẻ");
        List<Long> pool = phrases(5, mine);
        List<Long> rest = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            rest.add(phrase("station", "PHRASE"));
        }
        long user = member();
        String name = "Dev bộ thẻ " + java.util.UUID.randomUUID().toString().substring(0, 8);
        jdbc.update("INSERT INTO catalog_items (scope, name, is_other, sort_order, is_active) VALUES ('BLOG_TOPIC', ?, FALSE, 70, TRUE)", name);
        long topicId = jdbc.queryForObject("SELECT id FROM catalog_items WHERE scope = 'BLOG_TOPIC' AND name = ?", Long.class, name);
        Map<String, List<String>> before = new java.util.LinkedHashMap<>(questSettings.getInterest().getBlogTopics());
        Map<String, List<String>> mapping = new java.util.LinkedHashMap<>(before);
        mapping.put(name, List.of("topic:" + mine));
        questSettings.getInterest().setBlogTopics(mapping);
        try {
            jdbc.update("INSERT INTO interactions (user_id, topic_id, kind) VALUES (?, ?, 'INTEREST')", user, topicId);

            JsonNode plain = data(forceToday(user, "LISTEN_PHRASES", "FLASH_REVIEW").andExpect(status().isOk()));
            assertThat(codes(plain)).containsExactly("FLASH_REVIEW", "LISTEN_PHRASES");
            assertThat(quest(plain, "FLASH_REVIEW").path("target").asInt()).isEqualTo(10);
            assertThat(quest(plain, "LISTEN_PHRASES").path("target").asInt()).isEqualTo(3);
            assertThat(quest(plain, "FLASH_REVIEW").get("reason").isNull()).as("default: as without interests").isTrue();
            assertThat(quest(plain, "LISTEN_PHRASES").get("reason").isNull()).isTrue();
            assertThat(quest(plain, "FLASH_REVIEW").path("description").asText())
                    .isEqualTo("Trả lời 10 thẻ chọn cho bạn hôm nay, Chưa thuộc hay Đã thuộc đều được.");
            assertThat(phraseIds(quest(plain, "FLASH_REVIEW"))).hasSize(10)
                    .doesNotContainAnyElementsOf(phraseIds(quest(plain, "LISTEN_PHRASES")));
            assertThat(plain.path("interests").path(0).path("name").asText()).isEqualTo(name);
            JsonNode again = data(forceToday(user, "FLASH_REVIEW", "LISTEN_PHRASES").andExpect(status().isOk()));
            assertThat(ids(again)).doesNotContainAnyElementsOf(ids(plain));
            assertThat(phraseIds(quest(again, "FLASH_REVIEW"))).as("the same Member and day: the same deck")
                    .isEqualTo(phraseIds(quest(plain, "FLASH_REVIEW")));
            assertThat(phraseIds(quest(again, "LISTEN_PHRASES"))).isEqualTo(phraseIds(quest(plain, "LISTEN_PHRASES")));

            JsonNode following = data(call(HttpMethod.PUT, "/api/dev/quests/today", user, "USER",
                    "{\"codes\":[\"FLASH_REVIEW\",\"LISTEN_PHRASES\"],\"followInterests\":true}")
                    .andExpect(status().isOk()));
            JsonNode listen = quest(following, "LISTEN_PHRASES");
            assertThat(phraseIds(listen)).hasSize(3).isSubsetOf(pool);
            assertThat(listen.path("reason").path("code").asText()).isEqualTo("INTEREST");
            assertThat(listen.path("reason").path("label").asText()).isEqualTo("Chủ đề bạn quan tâm");
            assertThat(listen.path("reason").path("detail").asText()).isEqualTo(name);
            JsonNode flash = quest(following, "FLASH_REVIEW");
            List<Long> deck = phraseIds(flash);
            assertThat(deck).hasSize(10).doesNotContainAnyElementsOf(phraseIds(listen));
            assertThat(deck.subList(0, 2)).as("the interest's 2 entries left first").isSubsetOf(pool);
            assertThat(deck.subList(2, 10)).isSubsetOf(rest);
            assertThat(flash.path("reason").path("detail").asText()).isEqualTo(name);
            assertThat(flash.path("description").asText())
                    .isEqualTo("Trả lời 10 thẻ chọn theo chủ đề bạn quan tâm, Chưa thuộc hay Đã thuộc đều được.");
        } finally {
            questSettings.getInterest().setBlogTopics(before);
            jdbc.update("DELETE FROM interactions WHERE topic_id = ? AND kind = 'INTEREST'", topicId);
            jdbc.update("DELETE FROM catalog_items WHERE scope = 'BLOG_TOPIC' AND id = ?", topicId);
        }
    }

    @Test
    void listenPhrasesNeedsAnEntryInTheLibrary() throws Exception {
        freshDay();
        isolateLibrary();
        long user = member();
        String impossible = "Nhiệm vụ LISTEN_PHRASES không làm được với dữ liệu hiện tại.";
        forceToday(user, "LISTEN_PHRASES").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.data.codes").value(impossible));
        long only = phrase("konbini", "VOCAB");
        JsonNode one = data(forceToday(user, "LISTEN_PHRASES").andExpect(status().isOk()));
        assertThat(codes(one)).containsExactly("LISTEN_PHRASES");
        assertThat(quest(one, "LISTEN_PHRASES").path("title").asText()).isEqualTo("Nghe 1 câu tiếng Nhật");
        assertThat(phraseIds(quest(one, "LISTEN_PHRASES"))).containsExactly(only);
    }

    /**
     * Days made before 30/11/2026 held LEARN_NEW, REVIEW_LEARNING, PHRASE_OF_DAY or TOPIC: forced through the API
     * they are made as then (FLASH_REVIEW without a deck, any answer counts), still show (without entries of their
     * own) and count as before.
     */
    @Test
    void codesNoLongerOfferedStillShowAndCountWhenForced() throws Exception {
        LocalDate day = freshDay();
        isolateLibrary();
        String topic = topic("Ngày cũ");
        List<Long> lib = phrases(6, topic);
        long user = member();
        for (int i = 0; i < 5; i++) {
            jdbc.update("INSERT INTO interactions (user_id, phrase_id, kind, value) VALUES (?, ?, 'CARD', 0)",
                    user, lib.get(i));
        }

        JsonNode set = data(forceToday(user, "FLASH_REVIEW", "LEARN_NEW", "REVIEW_LEARNING", "TOPIC", "PHRASE_OF_DAY")
                .andExpect(status().isOk()));

        assertThat(codes(set)).containsExactly("FLASH_REVIEW", "LEARN_NEW", "REVIEW_LEARNING", "TOPIC",
                "PHRASE_OF_DAY");
        assertThat(quest(set, "FLASH_REVIEW").path("description").asText())
                .isEqualTo("Trả lời 6 thẻ khác nhau, Chưa thuộc hay Đã thuộc đều được.");
        for (String code : List.of("FLASH_REVIEW", "LEARN_NEW", "REVIEW_LEARNING", "TOPIC", "PHRASE_OF_DAY")) {
            assertThat(quest(set, code).path("phrases").isArray()).as(code).isTrue();
            assertThat(quest(set, code).path("phrases")).as(code).isEmpty();
        }
        assertThat(quest(set, "LEARN_NEW").path("title").asText()).isEqualTo("Thuộc 3 mục mới");
        assertThat(quest(set, "TOPIC").path("title").asText()).isEqualTo("Ôn 5 thẻ chủ đề “Ngày cũ”");
        assertThat(quest(set, "REVIEW_LEARNING").path("title").asText()).isEqualTo("Luyện lại 5 thẻ “Chưa thuộc”");

        JsonNode change = answer(user, lib.get(0), true).path("quests");
        List<String> changed = new ArrayList<>();
        change.path("changed").forEach(c -> changed.add(c.path("code").asText()));
        assertThat(changed).containsExactlyInAnyOrder("FLASH_REVIEW", "LEARN_NEW", "REVIEW_LEARNING", "TOPIC");

        long phraseOfDay = quest(today(user), "PHRASE_OF_DAY").path("phrase").path("id").asLong();
        assertThat(lib).contains(phraseOfDay);
        JsonNode listened = listen(user, phraseOfDay);
        assertThat(listened.path("justCompleted").path(0).path("code").asText()).isEqualTo("PHRASE_OF_DAY");
        assertThat(quest(today(user), "PHRASE_OF_DAY").path("completed").asBoolean()).isTrue();
    }

    @Test
    void forcingReplacesTodaysSetAndThePointsItPaid() throws Exception {
        freshDay();
        isolateLibrary();
        long only = phrases(1).get(0);
        long user = member();
        JsonNode first = data(forceToday(user, "FLASH_REVIEW").andExpect(status().isOk()));
        answer(user, only, true);
        assertThat(pointsOf(user)).isEqualTo(2);

        JsonNode second = data(forceToday(user, "FLASH_REVIEW").andExpect(status().isOk()));

        assertThat(ids(second)).doesNotContainAnyElementsOf(ids(first));
        assertThat(quest(second, "FLASH_REVIEW").path("progress").asInt()).isZero();
        assertThat(second.path("bonus").path("completed").asBoolean()).isFalse();
        assertThat(second.path("coinsToday").asInt()).isZero();
        assertThat(second.path("wallet").path("points").asInt()).isZero();
        assertThat(second.path("questPoints").path("thisMonth").asInt()).isZero();
        assertThat(pointsOf(user)).isZero();
        assertThat(rows("SELECT COUNT(*) FROM user_quest_days WHERE user_id = ?", user)).isZero();
    }

    @Test
    void aCodeTheMemberCannotDoOrDoesNotExistIsRefusedAndChangesNothing() throws Exception {
        freshDay();
        isolateLibrary();
        List<Long> phrases = phrases(3);
        long user = member();
        JsonNode set = data(forceToday(user, "FLASH_REVIEW").andExpect(status().isOk()));
        answer(user, phrases.get(0), true);

        String impossible = "Nhiệm vụ REVIEW_LEARNING không làm được với dữ liệu hiện tại.";
        forceToday(user, "FLASH_REVIEW", "REVIEW_LEARNING").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(impossible))
                .andExpect(jsonPath("$.data.codes").value(impossible));
        String unknown = "Mã nhiệm vụ không hợp lệ: QUIZ.";
        forceToday(user, "FLASH_REVIEW", "QUIZ").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(unknown))
                .andExpect(jsonPath("$.data.codes").value(unknown));
        String none = "Hãy chọn ít nhất một mã nhiệm vụ.";
        for (String body : List.of("{\"codes\":[]}", "{}", "{\"codes\":\"TOPIC\"}", "{\"codes\":null}")) {
            call(HttpMethod.PUT, "/api/dev/quests/today", user, "USER", body).andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.data.codes").value(none));
        }

        // The refused calls cleared nothing: same quests, same progress, same points
        JsonNode now = today(user);
        assertThat(ids(now)).isEqualTo(ids(set));
        assertThat(quest(now, "FLASH_REVIEW").path("progress").asInt()).isEqualTo(1);
        assertThat(pointsOf(user)).isEqualTo(now.path("wallet").path("points").asInt());
    }

    // ---------------------------------------------------------------- who may call it

    @Test
    void guestsGet401AndStaffGetMsg18() throws Exception {
        freshDay();
        long moderator = user("MODERATOR", "ACTIVE");
        long academic = user("ACADEMIC_MANAGER", "ACTIVE");
        record Call(HttpMethod method, String url, String body) {
        }
        List<Call> calls = List.of(
                new Call(HttpMethod.DELETE, "/api/dev/quests/today", null),
                new Call(HttpMethod.POST, "/api/dev/quests/history", "{\"doneDays\":6}"),
                new Call(HttpMethod.PUT, "/api/dev/quests/today", "{\"codes\":[\"FLASH_REVIEW\"]}"),
                new Call(HttpMethod.DELETE, "/api/dev/quests/today?clearMonth=true", null));
        for (Call c : calls) {
            call(c.method(), c.url(), null, null, c.body()).andExpect(status().isUnauthorized());
            call(c.method(), c.url(), moderator, "MODERATOR", c.body()).andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.message").value(MSG18));
            call(c.method(), c.url(), academic, "ACADEMIC_MANAGER", c.body()).andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.message").value(MSG18));
        }
        assertThat(rows("SELECT COUNT(*) FROM point_transactions WHERE user_id IN (?, ?)", moderator, academic)).isZero();
        assertThat(rows("SELECT COUNT(*) FROM user_quest_days WHERE user_id IN (?, ?)", moderator, academic)).isZero();
    }

    @Test
    void anAddressTheApiDoesNotHaveIsA404WhileItIsOn() throws Exception {
        freshDay();
        long user = member();
        call(HttpMethod.DELETE, "/api/dev/quests/nothing", user, "USER", null).andExpect(status().isNotFound());
        call(HttpMethod.POST, "/api/dev/other", user, "USER", "{}").andExpect(status().isNotFound());
        // "PUT /api/dev/coins" was removed with the xu (K2)
        call(HttpMethod.PUT, "/api/dev/coins", user, "USER", "{\"coins\":600}").andExpect(status().isNotFound());
    }

    // ---------------------------------------------------------------- DELETE ?clearMonth=true

    @Test
    void clearMonthAlsoTakesBackThisMonthsQuestPointsAndKeepsTheRest() throws Exception {
        LocalDate day = freshDay();
        isolateLibrary();
        long only = phrases(1).get(0);
        long user = member();
        Timestamp thisMonth = Timestamp.from(day.withDayOfMonth(1).atStartOfDay(JAPAN).toInstant());
        Timestamp lastMonth = Timestamp.from(day.withDayOfMonth(1).atStartOfDay(JAPAN).toInstant().minusSeconds(1));
        // Quest points earlier this month and last month, points bought with xu, a pin's points
        jdbc.update("""
                INSERT INTO point_transactions (user_id, delta, reason, ref_type, ref_id, created_at) VALUES
                (?, 5, 'QUEST_DONE', 'QUEST', 911000001, ?),
                (?, 2, 'QUEST_STREAK', 'QUEST_DAY', 911000002, ?),
                (?, 4, 'QUEST_DONE', 'QUEST', 911000003, ?),
                (?, 1, 'COIN_EXCHANGE', 'COIN', 911000004, ?),
                (?, 15, 'PIN_APPROVED', 'PLACE', 911000005, ?)""",
                user, thisMonth, user, thisMonth, user, lastMonth, user, thisMonth, user, thisMonth);
        jdbc.update("UPDATE users SET points = 27 WHERE id = ?", user);
        forceToday(user, "FLASH_REVIEW").andExpect(status().isOk());
        answer(user, only, true);                                        // the last 2 of the cap: 8 + 2 = 10
        assertThat(pointsOf(user)).isEqualTo(29);
        assertThat(today(user).path("questPoints").path("monthLeft").asInt()).isZero();

        JsonNode wallet = data(clearTodayAndMonth(user).andExpect(status().isOk()));

        assertThat(wallet.path("points").asInt()).isEqualTo(29 - 2 - 5 - 2);
        assertThat(pointsOf(user)).isEqualTo(20);
        assertThat(bookOf(user)).isEqualTo(20);
        assertThat(jdbc.queryForList("SELECT reason FROM point_transactions WHERE user_id = ? ORDER BY reason",
                String.class, user)).containsExactly("COIN_EXCHANGE", "PIN_APPROVED", "QUEST_DONE");
        JsonNode fresh = today(user);
        assertThat(fresh.path("questPoints").path("thisMonth").asInt()).as("only the point bought with xu").isEqualTo(1);
        assertThat(fresh.path("questPoints").path("monthLeft").asInt()).isEqualTo(9);
    }
}
