package com.sep490.vsa.feature.work.qa;

import com.fasterxml.jackson.databind.JsonNode;
import com.sep490.vsa.feature.work.WorkTestSupport;
import com.sep490.vsa.feature.work.rules.WorkWarnings;
import org.springframework.test.web.servlet.ResultActions;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Helpers of the independent QA tests of "Sổ làm thêm". Same Spring context, database and clean-up as the module's own
 * flow tests (WorkTestSupport): random members, deleted after each test.
 */
abstract class QaSupport extends WorkTestSupport {

    static final String BASE = "/api/me/work";
    static final DateTimeFormatter MINUTE = DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm");

    static final List<String> SEVERITIES = List.of("NORMAL", "INFO", "WARNING", "LIMIT_REACHED", "LIMIT_EXCEEDED");

    static int rank(String severity) {
        int i = SEVERITIES.indexOf(severity);
        return i < 0 ? -1 : i;
    }

    static String at(LocalDateTime time) {
        return time.format(MINUTE);
    }

    static String at(LocalDate day, int hour, int minute) {
        return at(day.atTime(hour, minute));
    }

    /** Level of a 7-date term total, as the contract defines it (W = work_warn_minutes, L = 1680). */
    static String termLevel(int minutes, int warn) {
        if (minutes > 1680) {
            return "LIMIT_EXCEEDED";
        }
        if (minutes == 1680) {
            return "LIMIT_REACHED";
        }
        return minutes >= warn && warn < 1680 ? "WARNING" : "NORMAL";
    }

    static String vacationLevel(int minutes) {
        return minutes > 480 ? "LIMIT_EXCEEDED" : minutes == 480 ? "LIMIT_REACHED" : "NORMAL";
    }

    // ---------------------------------------------------------------- requests

    /** POST a shift; when the server asks (409 WMSG-05) send it again with its token, as "Vẫn lưu" does. */
    JsonNode saveShift(long user, long place, LocalDateTime start, LocalDateTime end, int breakMinutes)
            throws Exception {
        return saveShift(user, place, start, end, breakMinutes, false, null);
    }

    JsonNode saveShift(long user, long place, LocalDateTime start, LocalDateTime end, int breakMinutes,
                       boolean completed, String note) throws Exception {
        String body = shiftBody(place, start, end, breakMinutes, completed, note, null);
        ResultActions first = postAs(user, BASE + "/shifts", body);
        JsonNode answer = tree(first);
        assertWording(answer);
        if (status(first) == 409 && "WMSG-05".equals(answer.at("/data/code").asText())) {
            ResultActions again = postAs(user, BASE + "/shifts", shiftBody(place, start, end, breakMinutes, completed,
                    note, answer.at("/data/confirmToken").asText()));
            assertThat(status(again)).as(body(again)).isEqualTo(201);
            JsonNode saved = tree(again);
            assertWording(saved);
            return saved;
        }
        assertThat(status(first)).as(body + " → " + answer).isEqualTo(201);
        return answer;
    }

    long saveShiftId(long user, long place, LocalDateTime start, LocalDateTime end, int breakMinutes)
            throws Exception {
        return saveShift(user, place, start, end, breakMinutes).at("/data/shift/id").asLong();
    }

    String shiftBody(long place, LocalDateTime start, LocalDateTime end, int breakMinutes, boolean completed,
                     String note, String confirmToken) throws Exception {
        Map<String, Object> body = new java.util.LinkedHashMap<>();
        body.put("workPlaceId", place);
        body.put("start", at(start));
        body.put("end", at(end));
        body.put("breakMinutes", breakMinutes);
        body.put("completed", completed);
        if (note != null) {
            body.put("note", note);
        }
        if (confirmToken != null) {
            body.put("confirmToken", confirmToken);
        }
        return json.writeValueAsString(body);
    }

    /** A vacation through the API (confirmed when asked); its id. */
    long vacation(long user, String name, LocalDate start, LocalDate end) throws Exception {
        String body = "{\"name\":\"" + name + "\",\"startDate\":\"" + start + "\",\"endDate\":\"" + end + "\"}";
        ResultActions first = postAs(user, BASE + "/vacations", body);
        JsonNode answer = tree(first);
        if (status(first) == 409 && "WMSG-05".equals(answer.at("/data/code").asText())) {
            first = postAs(user, BASE + "/vacations", body.substring(0, body.length() - 1)
                    + ",\"confirmToken\":\"" + answer.at("/data/confirmToken").asText() + "\"}");
            answer = tree(first);
        }
        assertThat(status(first)).as(answer.toString()).isEqualTo(201);
        return answer.at("/data/vacation/id").asLong();
    }

    JsonNode overview(long user, LocalDate date) throws Exception {
        ResultActions result = getAs(user, BASE + "/overview" + (date == null ? "" : "?date=" + date));
        assertThat(status(result)).as(body(result)).isEqualTo(200);
        JsonNode node = tree(result);
        assertWording(node);
        return node.get("data");
    }

    /** The warnings of a rule code (TERM_WEEK, VACATION_DAY…) in a list of warnings. */
    static List<JsonNode> warnings(JsonNode list, String ruleCode) {
        List<JsonNode> out = new ArrayList<>();
        list.forEach(w -> {
            if (ruleCode.equals(w.path("ruleCode").asText())) {
                out.add(w);
            }
        });
        return out;
    }

    // ---------------------------------------------------------------- wording (BR-W15)

    /** Every "message" / "basisNote" text in the answer is free of WorkWarnings.FORBIDDEN_PHRASES. */
    static void assertWording(JsonNode node) {
        if (node == null) {
            return;
        }
        if (node.isObject()) {
            Iterator<Map.Entry<String, JsonNode>> fields = node.fields();
            while (fields.hasNext()) {
                Map.Entry<String, JsonNode> field = fields.next();
                JsonNode value = field.getValue();
                if (value.isTextual() && (field.getKey().equals("message") || field.getKey().equals("basisNote")
                        || field.getKey().equals("disclaimer"))) {
                    String text = value.asText().toLowerCase(Locale.ROOT);
                    for (String phrase : WorkWarnings.FORBIDDEN_PHRASES) {
                        assertThat(text).as("forbidden phrase in " + field.getKey() + ": " + value.asText())
                                .doesNotContain(phrase.toLowerCase(Locale.ROOT));
                    }
                } else {
                    assertWording(value);
                }
            }
        } else if (node.isArray()) {
            node.forEach(QaSupport::assertWording);
        }
    }

    // ---------------------------------------------------------------- concurrency

    /** Runs the calls at the same moment on their own threads; their results in order. */
    static <T> List<T> together(List<Callable<T>> calls) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(calls.size());
        try {
            CountDownLatch ready = new CountDownLatch(calls.size());
            CountDownLatch go = new CountDownLatch(1);
            List<Future<T>> futures = new ArrayList<>();
            for (Callable<T> call : calls) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    go.await();
                    return call.call();
                }));
            }
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            go.countDown();
            List<T> results = new ArrayList<>();
            for (Future<T> future : futures) {
                results.add(future.get(90, TimeUnit.SECONDS));
            }
            return results;
        } finally {
            pool.shutdownNow();
        }
    }

    /** Pairs of non-cancelled shifts of the member whose counted times meet (should never exist). */
    int overlappingPairs(long user) {
        return jdbc.queryForObject("""
                SELECT COUNT(*) FROM work_shifts a JOIN work_shifts b
                  ON a.user_id = b.user_id AND a.id < b.id AND a.start_at < b.end_at AND a.end_at > b.start_at
                WHERE a.user_id = ? AND a.status <> 'CANCELLED' AND b.status <> 'CANCELLED'""", Integer.class, user);
    }
}
