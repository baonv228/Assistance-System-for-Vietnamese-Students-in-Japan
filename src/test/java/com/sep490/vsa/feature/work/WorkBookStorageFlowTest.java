package com.sep490.vsa.feature.work;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.ResultActions;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * How V48 keeps vacations, settings, reminder marks ({@code work_books}), templates ({@code work_places.templates}) and
 * the figures ({@code work_rules}): numbers counted per member and never given twice, one member never reaching
 * another's, writes sent together all kept, and an id of one kind of figure refused by the pages of the others.
 */
class WorkBookStorageFlowTest extends WorkTestSupport {

    private static final String BASE = "/api/me/work";
    private static final String ADMIN = "/api/admin/work";

    private JsonNode done(ResultActions result, int expected) throws Exception {
        assertThat(status(result)).as(body(result)).isEqualTo(expected);
        return tree(result).path("data");
    }

    private static String vacation(String name, String from, String to) {
        return "{\"name\":\"" + name + "\",\"startDate\":\"" + from + "\",\"endDate\":\"" + to + "\"}";
    }

    private static String template(long place, String name, int day) {
        return "{\"workPlaceId\":" + place + ",\"name\":\"" + name + "\",\"weekdays\":[" + day
                + "],\"start\":\"18:00\",\"end\":\"22:00\",\"breakMinutes\":0}";
    }

    private List<Long> ids(long user, String url, String list) throws Exception {
        List<Long> ids = new ArrayList<>();
        done(getAs(user, BASE + url), 200).path(list).forEach(n -> ids.add(n.path("id").asLong()));
        return ids;
    }

    private long newTemplate(long user, long place, String name, int day) throws Exception {
        done(postAs(user, BASE + "/templates", template(place, name, day)), 201);
        return ids(user, "/templates", "templates").stream().mapToLong(Long::longValue).max().orElseThrow();
    }

    private String column(String sql, long id) {
        return jdbc.queryForObject(sql, String.class, id);
    }

    @Test
    void numbersAreCountedPerMemberAndNeverGivenTwice() throws Exception {
        long a = member();
        long b = member();
        long placeA = place(a, "Lawson A");
        long placeB = place(b, "Lawson B");
        long first = done(postAs(a, BASE + "/vacations", vacation("Xuân A", "2027-02-01", "2027-02-10")), 201)
                .at("/vacation/id").asLong();
        long second = newTemplate(a, placeA, "Tối A", 1);
        assertThat(second).as("one counter for both lists").isEqualTo(first + 1);
        long firstOfB = done(postAs(b, BASE + "/vacations", vacation("Xuân B", "2027-02-01", "2027-02-10")), 201)
                .at("/vacation/id").asLong();
        long secondOfB = newTemplate(b, placeB, "Tối B", 1);
        assertThat(firstOfB).isEqualTo(first);
        assertThat(secondOfB).isEqualTo(second);

        // the same number of two members: each reaches only their own
        done(putAs(a, BASE + "/vacations/" + first, vacation("Xuân A mới", "2027-02-01", "2027-02-12")), 200);
        done(putAs(a, BASE + "/templates/" + second, template(placeA, "Tối A mới", 2)), 200);
        assertThat(column("SELECT vacations->>'$[0].name' FROM work_books WHERE user_id = ?", b)).isEqualTo("Xuân B");
        assertThat(column("SELECT templates->>'$[0].name' FROM work_places WHERE id = ?", placeB)).isEqualTo("Tối B");
        done(deleteAs(a, BASE + "/vacations/" + first), 200);
        done(deleteAs(a, BASE + "/templates/" + second), 200);
        assertThat(ids(b, "/vacations", "vacations")).containsExactly(firstOfB);
        assertThat(ids(b, "/templates", "templates")).containsExactly(secondOfB);
        assertThat(status(deleteAs(a, BASE + "/vacations/" + first))).isEqualTo(404);
        assertThat(status(putAs(a, BASE + "/templates/" + second, template(placeA, "x", 2)))).isEqualTo(404);

        // both lists are empty again: NULL, and the next number goes on
        assertThat(column("SELECT vacations FROM work_books WHERE user_id = ?", a)).isNull();
        assertThat(column("SELECT templates FROM work_places WHERE id = ?", placeA)).isNull();
        assertThat(newTemplate(a, placeA, "Sau khi xóa", 3)).isEqualTo(second + 1);
    }

    @Test
    void aTemplateMovedToAnotherPlaceKeepsItsNumberAndGoesWithItsPlace() throws Exception {
        long me = member();
        long from = place(me, "Quán cũ");
        long to = place(me, "Quán mới");
        long stays = newTemplate(me, from, "Ở lại", 1);
        long moved = newTemplate(me, from, "Chuyển đi", 2);

        done(putAs(me, BASE + "/templates/" + moved, template(to, "Chuyển đi", 2)), 200);
        assertThat(column("SELECT JSON_EXTRACT(templates, '$[*].id') FROM work_places WHERE id = ?", from))
                .isEqualTo("[" + stays + "]");
        assertThat(column("SELECT JSON_EXTRACT(templates, '$[*].id') FROM work_places WHERE id = ?", to))
                .isEqualTo("[" + moved + "]");
        assertThat(ids(me, "/templates", "templates")).as("newest first").containsExactly(moved, stays);

        // deleting the place (second "yes") takes its templates, not the other place's
        assertThat(status(deleteAs(me, BASE + "/places/" + to))).isEqualTo(409);
        done(deleteAs(me, BASE + "/places/" + to + "?confirm=true"), 200);
        assertThat(ids(me, "/templates", "templates")).containsExactly(stays);
    }

    @Test
    void whatIsTypedComesBackAsItWas() throws Exception {
        long me = member();
        long place = place(me, "Quán");
        String name = "Nghỉ \\\"xuân\\\" \\\\ 春休み 😀 <b>";
        done(postAs(me, BASE + "/vacations", "{\"name\":\"" + name
                + "\",\"startDate\":\"2027-02-01\",\"endDate\":\"2027-02-10\",\"note\":\"O'Brien 100%\"}"), 201);
        JsonNode vacation = done(getAs(me, BASE + "/vacations"), 200).at("/vacations/0");
        assertThat(vacation.path("name").asText()).isEqualTo("Nghỉ \"xuân\" \\ 春休み 😀 <b>");
        assertThat(vacation.path("note").asText()).isEqualTo("O'Brien 100%");
        assertThat(vacation.path("startDate").asText()).isEqualTo("2027-02-01");
        done(postAs(me, BASE + "/templates", "{\"workPlaceId\":" + place + ",\"name\":\"" + name
                + "\",\"weekdays\":[1,7],\"start\":\"22:00\",\"end\":\"05:00\",\"breakMinutes\":60,"
                + "\"nightBreakMinutes\":30}"), 201);
        JsonNode template = done(getAs(me, BASE + "/templates"), 200).at("/templates/0");
        assertThat(template.path("name").asText()).isEqualTo("Nghỉ \"xuân\" \\ 春休み 😀 <b>");
        assertThat(template.path("start").asText()).startsWith("22:00");
        assertThat(template.path("end").asText()).startsWith("05:00");
        assertThat(template.path("nightBreakMinutes").asInt()).isEqualTo(30);
    }

    @Test
    void writesSentTogetherAreAllKept() throws Exception {
        for (int round = 0; round < 3; round++) {
            long me = member();
            long place = place(me, "Lawson");
            List<Callable<Integer>> calls = new ArrayList<>();
            for (int i = 0; i < 4; i++) {
                LocalDate from = LocalDate.of(2027, 2, 1).plusDays(10L * i);
                String body = vacation("Nghỉ " + i, from.toString(), from.plusDays(5).toString());
                calls.add(() -> status(postAs(me, BASE + "/vacations", body)));
                String template = template(place, "Ca " + i, i + 1);
                calls.add(() -> status(postAs(me, BASE + "/templates", template)));
            }
            calls.add(() -> status(putAs(me, BASE + "/settings", "{\"alertsEnabled\":false}")));

            ExecutorService pool = Executors.newFixedThreadPool(calls.size());
            try {
                CountDownLatch go = new CountDownLatch(1);
                List<Future<Integer>> answers = new ArrayList<>();
                for (Callable<Integer> call : calls) {
                    answers.add(pool.submit(() -> {
                        go.await();
                        return call.call();
                    }));
                }
                go.countDown();
                for (Future<Integer> answer : answers) {
                    assertThat(answer.get()).isIn(200, 201);
                }
            } finally {
                pool.shutdownNow();
            }
            List<Long> given = new ArrayList<>(ids(me, "/vacations", "vacations"));
            assertThat(given).hasSize(4);
            given.addAll(ids(me, "/templates", "templates"));
            assertThat(given).hasSize(8).doesNotHaveDuplicates();
            assertThat(jdbc.queryForObject("SELECT CONCAT(alerts_enabled, ' ', last_item_id) FROM work_books "
                    + "WHERE user_id = ?", String.class, me)).isEqualTo("0 8");
        }
    }

    @Test
    void aFigureIsReachedOnlyThroughThePagesOfItsKind() throws Exception {
        long admin = user("ADMIN", "ACTIVE");
        long rule = jdbc.queryForObject("SELECT MIN(id) FROM work_rules WHERE rule_code = 'TERM_WEEK'", Long.class);
        long wage = jdbc.queryForObject("SELECT MIN(id) FROM work_rules WHERE rule_code = 'MIN_WAGE'", Long.class);
        long threshold = jdbc.queryForObject("SELECT MIN(id) FROM work_rules WHERE applies_to IS NOT NULL", Long.class);
        long rows = jdbc.queryForObject("SELECT COUNT(*) FROM work_rules", Long.class);
        for (Object[] wrong : new Object[][]{{"/rule-versions/", wage}, {"/rule-versions/", threshold},
                {"/min-wages/", rule}, {"/min-wages/", threshold}, {"/income-thresholds/", rule},
                {"/income-thresholds/", wage}}) {
            assertThat(status(deleteAs(admin, "ADMIN", ADMIN + wrong[0] + wrong[1]))).as(wrong[0] + "" + wrong[1])
                    .isEqualTo(404);
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM work_rules", Long.class)).isEqualTo(rows);
        // each page lists its own kind only
        assertThat(body(getAs(admin, "ADMIN", ADMIN + "/rule-versions"))).contains("TERM_WEEK")
                .doesNotContain("MIN_WAGE").doesNotContain("NO_TAX_SALARY");
        assertThat(body(getAs(admin, "ADMIN", ADMIN + "/income-thresholds"))).contains("NO_TAX_SALARY")
                .doesNotContain("TERM_WEEK");
    }

    @Test
    void deletingTheAccountEmptiesTheBook() throws Exception {
        long me = member();
        long place = place(me, "Lawson");
        done(postAs(me, BASE + "/vacations", vacation("Xuân", "2027-02-01", "2027-02-10")), 201);
        newTemplate(me, place, "Tối", 1);
        done(deleteAs(me, "/api/me"), 200);
        for (String table : List.of("work_books", "work_places", "work_shifts", "work_pay_records", "work_place_wages")) {
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM " + table + " WHERE user_id = ?", Integer.class, me))
                    .as(table).isZero();
        }
    }
}
