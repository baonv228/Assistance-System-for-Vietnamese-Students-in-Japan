package com.sep490.vsa.feature.work;

import java.sql.SQLException;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * SQL errors that mean "this database has not run every migration of Sổ làm thêm yet" (V32–V34, V45, V48; the shared
 * database keeps Flyway off, so a merged migration waits there until someone applies it). Controllers of the
 * module answer them with 503 WMSG-11 ({@link WorkException#notMigrated()}) instead of "Có lỗi xảy ra"; every other
 * SQL error stays a 500.
 */
public final class WorkSqlErrors {

    /** MySQL ER_NO_SUCH_TABLE. */
    static final int NO_SUCH_TABLE = 1146;
    /** MySQL ER_BAD_FIELD_ERROR ("Unknown column"). */
    static final int UNKNOWN_COLUMN = 1054;
    /** Columns added to tables of an earlier migration: V33, V45, V48. */
    static final List<String> ADDED_COLUMNS = List.of("planned_night_break_minutes", "actual_night_break_minutes",
            "template_id", "payroll_settings", "deductions", "templates");

    private static final Pattern MISSING_TABLE = Pattern.compile("Table '(?:[^.']+\\.)?(work_[a-z_]+)' doesn't exist");
    private static final Pattern UNKNOWN = Pattern.compile("Unknown column '(?:[^']*\\.)?([a-z_]+)'");

    private WorkSqlErrors() {
    }

    /** True when the error (or a cause) is a missing {@code work_…} table or one of its later columns. */
    public static boolean notMigrated(Throwable error) {
        return missingPart(error) != null;
    }

    /** The missing {@code work_…} table or column the error names, else null (for the one WARN line). */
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
                if (column != null && ADDED_COLUMNS.contains(column)) {
                    return name.group(1);
                }
            }
        }
        return null;
    }
}
