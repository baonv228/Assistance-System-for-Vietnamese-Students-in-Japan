package com.sep490.vsa.common.db;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Block K7 transition: delete this class, its two calls (FaqService, GuideService), its test
 * {@code OldTopicCodeMirrorFlowTest} with that test's fixture
 * {@code src/test/resources/migration-trials/K7/topic-code-of-row.sql}, and the calls of {@link #write} in
 * {@code K7MigrationFlowTest} in the change that turns {@code docs/database/rut-gon-50-bang/contract/K7.sql} into a
 * migration, which drops the old column (header item 3 there).
 * <p>
 * The code of before K7 (senpaioi.com until it runs this code) reads the topic of an FAQ entry or a guide from the old
 * column {@code topic_code}; its FAQ pages even join on it, so an entry without a code would vanish there. So after the
 * K7 code saved such a row (by {@code topic_id}), the code of that topic is copied into {@code topic_code} while the
 * column exists. The code of before writes only {@code topic_code}, so a row whose two columns name different topics
 * was written last by the code of before, and the contract's section 2 takes its {@code topic_code}; a guide whose
 * topic the K7 code cleared has both empty and stays without a topic. This class and its test are the coexistence
 * piece allowed by DECISIONS G11 (a); that test fails once a migration has dropped the column, so this class, its two
 * calls, the test and its fixture go in the same change as the contract.
 * <p>
 * The copy never changes {@code updated_at} (the column is {@code ON UPDATE CURRENT_TIMESTAMP}): the row keeps the
 * time its own save gave it.
 */
public final class OldTopicCodeMirror {

    /** The two tables that keep the old column until the contract step. */
    public enum Table {
        FAQ_ENTRIES("faq_entries"),
        GUIDE_ITEMS("guide_items");

        private final String sqlName;

        Table(String sqlName) {
            this.sqlName = sqlName;
        }
    }

    private OldTopicCodeMirror() {
    }

    /**
     * Copies the code of the row's topic ({@code NULL} without one) into its old column, when the table still has
     * it. Call it after the row was written in the same transaction: the table's metadata lock is then held, so the
     * contract's {@code ALTER TABLE ... DROP COLUMN} either ran before (the column is gone, nothing to do) or waits for
     * this commit. A topic the code of before does not know (its foreign key refuses the code; the K7 code adds no FAQ
     * or guide topic, only test rows do) leaves the old column empty.
     */
    public static void write(JdbcTemplate jdbc, Table table, long id) {
        Integer columns = jdbc.queryForObject("""
                SELECT COUNT(*) FROM information_schema.columns
                WHERE table_schema = DATABASE() AND table_name = ? AND column_name = 'topic_code'""",
                Integer.class, table.sqlName);
        if (columns == null || columns == 0) {
            return;
        }
        try {
            jdbc.update("UPDATE " + table.sqlName + " t LEFT JOIN catalog_items c ON c.id = t.topic_id "
                    + "SET t.topic_code = c.code, t.updated_at = t.updated_at WHERE t.id = ?", id);
        } catch (DataIntegrityViolationException unknownToTheCodeOfBefore) {
            // only this statement failed (InnoDB rolls back the statement, not the transaction)
            jdbc.update("UPDATE " + table.sqlName + " SET topic_code = NULL, updated_at = updated_at WHERE id = ?", id);
        }
    }
}
