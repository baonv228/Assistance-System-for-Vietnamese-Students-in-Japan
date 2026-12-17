package com.sep490.vsa.feature.work;

import com.sep490.vsa.common.dto.ApiResponse;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.BadSqlGrammarException;

import java.sql.SQLException;
import java.sql.SQLSyntaxErrorException;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Which SQL errors read as "V32 has not reached this database" (WorkController.sqlError): only MySQL's 1146 naming a
 * {@code work_…} table. Every other SQL error stays a 500.
 */
class WorkMissingTableTest {

    private static BadSqlGrammarException grammar(SQLException cause) {
        return new BadSqlGrammarException("PreparedStatementCallback", "SELECT 1", cause);
    }

    private static SQLException missing(String message) {
        return new SQLSyntaxErrorException(message, "42S02", 1146);
    }

    @Test
    void aMissingWorkTableIsNamed() {
        assertThat(WorkController.missingWorkTable(grammar(missing("Table 'asvsj.work_shifts' doesn't exist"))))
                .isEqualTo("work_shifts");
        assertThat(WorkController.missingWorkTable(grammar(missing("Table 'asvsj_v31.work_rule_versions' doesn't exist"))))
                .isEqualTo("work_rule_versions");
        assertThat(WorkController.missingWorkTable(missing("Table 'work_places' doesn't exist"))).isEqualTo("work_places");
        // the SQL error deeper in the chain
        RuntimeException wrapped = new RuntimeException("outer", grammar(missing("Table 'db.work_vacations' doesn't exist")));
        assertThat(WorkController.missingWorkTable(wrapped)).isEqualTo("work_vacations");
    }

    @Test
    void otherSqlErrorsAreNotTakenForIt() {
        // another table missing, an unknown column of a work table, a syntax error, no SQL error at all
        assertThat(WorkController.missingWorkTable(grammar(missing("Table 'asvsj.users' doesn't exist")))).isNull();
        assertThat(WorkController.missingWorkTable(grammar(missing("Table 'asvsj.homework_notes' doesn't exist"))))
                .isNull();
        assertThat(WorkController.missingWorkTable(grammar(new SQLSyntaxErrorException(
                "Unknown column 'actual_start' in 'field list' of work_shifts", "42S22", 1054)))).isNull();
        assertThat(WorkController.missingWorkTable(grammar(new SQLSyntaxErrorException(
                "You have an error in your SQL syntax near 'work_shifts'", "42000", 1064)))).isNull();
        assertThat(WorkController.missingWorkTable(grammar(new SQLSyntaxErrorException(
                "Table 'asvsj.work_shifts' doesn't exist", "42S02", 0)))).isNull();
        assertThat(WorkController.missingWorkTable(new IllegalStateException("Table 'a.work_shifts' doesn't exist")))
                .isNull();
        assertThat(WorkController.missingWorkTable(null)).isNull();
    }

    @Test
    void theHandlerAnswersWmsg11OrRethrowsTheSameError() {
        WorkController controller = new WorkController(true, null, null, null, null, null, null, null, null, null);

        ResponseEntity<ApiResponse<Object>> answer =
                controller.sqlError(grammar(missing("Table 'asvsj.work_shifts' doesn't exist")));
        assertThat(answer.getStatusCode().value()).isEqualTo(503);
        assertThat(answer.getBody().success()).isFalse();
        assertThat(answer.getBody().message()).isEqualTo(WorkException.NOT_MIGRATED);
        assertThat(answer.getBody().data()).isEqualTo(Map.of("code", "WMSG-11"));

        BadSqlGrammarException other = grammar(missing("Table 'asvsj.users' doesn't exist"));
        assertThatThrownBy(() -> controller.sqlError(other)).isSameAs(other);
    }
}
