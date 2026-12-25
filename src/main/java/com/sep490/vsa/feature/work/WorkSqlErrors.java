package com.sep490.vsa.feature.work;

import java.sql.SQLException;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * SQL errors that mean "this database has not run the migrations of Sổ làm thêm yet" (V32 Phase 1, V33 Phase 2/3; the
 * shared database keeps Flyway off, so a merged migration waits there until someone applies it). Controllers of the
 * module answer them with 503 WMSG-11 ({@link WorkException#notMigrated()}) instead of "Có lỗi xảy ra"; every other
 * SQL error stays a 500.
 */
public final class WorkSqlErrors {

    /** MySQL ER_NO_SUCH_TABLE. */
    static final int NO_SUCH_TABLE = 1146;
    /** MySQL ER_BAD_FIELD_ERROR ("Unknown column"). */
    static final int UNKNOWN_COLUMN = 1054;
    /** Columns V33 added to tables of V32. */
    static final List<String> V33_COLUMNS = List.of("rate_pct", "amount_yen", "planned_night_break_minutes",
            "actual_night_break_minutes", "template_id");
    /**
     * Columns V45 added (after-tax contract §6.6). WorkPayrollSchema keeps every statement away from them while they
     * are missing; these names are only the safety net for one dropped after the check.
     */
    static final List<String> V45_COLUMNS = List.of("payroll_settings", "tax_settings", "deductions");

    private static final Pattern MISSING_TABLE = Pattern.compile("Table '(?:[^.']+\\.)?(work_[a-z_]+)' doesn't exist");
    private static final Pattern UNKNOWN = Pattern.compile("Unknown column '(?:[^']*\\.)?([a-z_]+)'");

    private WorkSqlErrors() {
    }

    /** True when the error (or a cause) is a missing {@code work_…} table or a missing column of V33. */
    public static boolean notMigrated(Throwable error) {
        return missingPart(error) != null;
    }

    /** The missing {@code work_…} table or V33 column the error names, else null (for the one WARN line). */
    public static String missingPart(Throwable error) {
        for (Throwable t = error; t != null; t = t.getCause() == t ? null : t.getCause()) {
            if (!(t instanceof SQLException sql) || sql.getMessage() == null) {
                continue;
            }
            if (sql.getErrorCode() == NO_SUCH_TABLE) {
                Matcher name = MISSING_TABLE.matcher(sql.getMessage());
                if (name.find()) {
                    return name.group(1);
                }
            }
            if (sql.getErrorCode() == UNKNOWN_COLUMN) {
                Matcher name = UNKNOWN.matcher(sql.getMessage());
                String column = name.find() ? name.group(1).toLowerCase(Locale.ROOT) : null;
                if (column != null && (V33_COLUMNS.contains(column) || V45_COLUMNS.contains(column))) {
                    return name.group(1);
                }
            }
        }
        return null;
    }
}
