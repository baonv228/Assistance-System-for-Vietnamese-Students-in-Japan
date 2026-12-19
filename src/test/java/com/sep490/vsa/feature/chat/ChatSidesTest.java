package com.sep490.vsa.feature.chat;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

/**
 * The text {@link ChatSides} builds (V44, block K10): each member's side of a conversation is the {@code low_*} or the
 * {@code high_*} columns of {@code chat_conversations}. Pure unit test; the SQL itself runs in the flow tests.
 */
class ChatSidesTest {

    @Test
    void membersHoldsBothBranchesWithTheirOwnColumns() {
        String sql = ChatSides.members("c.user_{s}_id = ? AND c.{s}_state = ?");

        assertThat(sql).startsWith("(SELECT ").endsWith(") me").doesNotContain("{", "}")
                .contains(" UNION ALL ").doesNotContain("UNION SELECT");
        String[] branches = sql.substring(1, sql.length() - ") me".length()).split(" UNION ALL ");
        assertThat(branches).hasSize(2);
        assertThat(branches[0])
                .contains("c.id AS conversation_id", "c.user_low_id AS user_id", "c.user_high_id AS peer_id",
                        "c.low_state AS state", "c.low_last_read_id AS last_read_id",
                        "c.low_cleared_id AS cleared_id", "c.low_notified_up_to_id AS notified_up_to_id",
                        "c.low_emailed_at AS emailed_at", "c.low_pushed_at AS pushed_at",
                        "c.low_updated_at AS updated_at", "FROM chat_conversations c",
                        "WHERE c.user_low_id = ? AND c.low_state = ?")
                .doesNotContain("c.high_", "c.user_high_id AS user_id");
        assertThat(branches[1])
                .contains("c.user_high_id AS user_id", "c.user_low_id AS peer_id", "c.high_state AS state",
                        "c.high_last_read_id AS last_read_id", "c.high_cleared_id AS cleared_id",
                        "c.high_notified_up_to_id AS notified_up_to_id", "c.high_emailed_at AS emailed_at",
                        "c.high_pushed_at AS pushed_at", "c.high_updated_at AS updated_at",
                        "WHERE c.user_high_id = ? AND c.high_state = ?")
                .doesNotContain("c.low_", "c.user_low_id AS user_id");
        // the same ten columns, in the same order, so the UNION lines them up
        assertThat(branches[0].replace("low", "X").replace("high", "Y"))
                .isEqualTo(branches[1].replace("high", "X").replace("low", "Y"));
    }

    @Test
    void allHasNoCondition() {
        assertThat(ChatSides.ALL).doesNotContain("WHERE", "?", "{").contains(" UNION ALL ").endsWith(") me");
        assertThat(ChatSides.members(null)).isEqualTo(ChatSides.ALL);
    }

    @Test
    void twiceRepeatsTheArgumentsInOrder() {
        assertThat(ChatSides.twice(7L, "REQUEST")).containsExactly(7L, "REQUEST", 7L, "REQUEST");
        assertThat(ChatSides.twice(3L)).containsExactly(3L, 3L);
        assertThat(ChatSides.twice()).isEmpty();
    }

    @Test
    void updateRunsOnceForEachSideWithTheSameArguments() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);

        ChatSides.update(jdbc, "UPDATE chat_conversations c SET c.{s}_state = ? WHERE c.id = ? AND c.user_{s}_id = ?",
                "ACCEPTED", 5L, 10L);

        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(jdbc, times(2)).update(sql.capture(), eq("ACCEPTED"), eq(5L), eq(10L));
        assertThat(sql.getAllValues()).containsExactly(
                "UPDATE chat_conversations c SET c.low_state = ? WHERE c.id = ? AND c.user_low_id = ?",
                "UPDATE chat_conversations c SET c.high_state = ? WHERE c.id = ? AND c.user_high_id = ?");
        InOrder order = inOrder(jdbc);
        order.verify(jdbc).update(eq(sql.getAllValues().get(0)), eq("ACCEPTED"), eq(5L), eq(10L));
        order.verify(jdbc).update(eq(sql.getAllValues().get(1)), eq("ACCEPTED"), eq(5L), eq(10L));
    }
}
