package com.sep490.vsa.feature.moderation.corpus;

import com.sep490.vsa.feature.moderation.ContentFilter.Level;
import com.sep490.vsa.feature.moderation.collisions.BannedKeywordSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.PreparedStatementCreator;
import org.springframework.jdbc.core.PreparedStatementSetter;
import org.springframework.jdbc.core.ResultSetExtractor;
import org.springframework.jdbc.core.SqlProvider;

import java.io.IOException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * The {@code banned_keywords} rows exactly as the migrations leave them (keywords from the INSERTs, levels from the
 * {@code UPDATE banned_keywords SET level = … WHERE keyword IN (…)} statements since V46) behind a {@link JdbcTemplate}
 * without a database, so the measured numbers follow the real list. It answers any SELECT of plain columns of that
 * table (all rows, by id) and {@code ModerationSchema}'s question about the columns of V46; another query fails naming
 * its SQL.
 */
final class KeywordTable extends JdbcTemplate {

    record Row(long id, String keyword, Level level) {
    }

    private static final Pattern LEVELS = Pattern.compile(
            "UPDATE\\s+banned_keywords\\s+SET\\s+level\\s*=\\s*'(\\w+)'\\s+WHERE\\s+keyword\\s+IN\\s*\\(([^;]*)\\)\\s*;",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern QUOTED = Pattern.compile("'((?:[^']|'')*)'");
    private static final Pattern SELECT_LIST = Pattern.compile("^\\s*SELECT\\s+(.*?)\\s+FROM\\s+banned_keywords\\b",
            Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    private static final List<String> V46_COLUMNS = List.of("banned_keywords.level", "moderation_scans.hold_state",
            "moderation_scans.text_hash", "moderation_scans.decided_by", "moderation_scans.decided_at");

    private final List<Row> rows;

    private KeywordTable(List<Row> rows) {
        this.rows = rows;
    }

    static KeywordTable fromMigrations(Path folder) throws IOException {
        Map<String, Level> levels = new LinkedHashMap<>();
        List<Path> files;
        try (Stream<Path> all = Files.list(folder)) {
            files = all.filter(f -> f.getFileName().toString().matches("V\\d+.*\\.sql"))
                    .sorted((a, b) -> Integer.compare(version(a), version(b))).toList();
        }
        for (Path file : files) {
            String sql = Files.readString(file, StandardCharsets.UTF_8).replaceAll("(?m)(^|\\s)--.*$", "");
            Matcher update = LEVELS.matcher(sql);
            while (update.find()) {
                Matcher word = QUOTED.matcher(update.group(2));
                while (word.find()) {
                    levels.put(key(word.group(1)), Level.valueOf(update.group(1)));
                }
            }
        }
        List<Row> rows = new ArrayList<>();
        for (BannedKeywordSource.SourcedKeyword k : BannedKeywordSource.fromMigrations(folder)) {
            Level level = levels.remove(key(k.keyword()));
            rows.add(new Row(rows.size() + 1L, k.keyword(), level == null ? Level.BLOCK : level));
        }
        if (!levels.isEmpty()) {
            throw new IllegalStateException("A migration gives a level to keywords no migration adds: " + levels.keySet());
        }
        return new KeywordTable(List.copyOf(rows));
    }

    List<Row> rows() {
        return rows;
    }

    /** The level of a keyword written as in the migrations, or null when they do not hold it. */
    Level level(String keyword) {
        return rows.stream().filter(r -> key(r.keyword()).equals(key(keyword))).map(Row::level).findFirst().orElse(null);
    }

    private static int version(Path file) {
        return Integer.parseInt(file.getFileName().toString().replaceAll("^V(\\d+).*$", "$1"));
    }

    private static String key(String keyword) {
        return keyword.strip().toLowerCase(Locale.ROOT);
    }

    // ---------------------------------------------------------------- JdbcTemplate without a database

    @Override
    public void afterPropertiesSet() {
        // no DataSource on purpose
    }

    @Override
    public <T> T query(String sql, ResultSetExtractor<T> extractor) {
        return answer(sql, extractor);
    }

    @Override
    public <T> T query(PreparedStatementCreator creator, PreparedStatementSetter setter, ResultSetExtractor<T> extractor) {
        return answer(creator instanceof SqlProvider p ? p.getSql() : "unknown SQL", extractor);
    }

    private <T> T answer(String sql, ResultSetExtractor<T> extractor) {
        List<Map<String, Object>> result = new ArrayList<>();
        Matcher select = SELECT_LIST.matcher(sql);
        if (sql.toLowerCase(Locale.ROOT).matches("(?s).*\\bfrom\\s+banned_keywords\\b.*\\bwhere\\b.*")) {
            throw new IllegalStateException("KeywordTable does not filter rows: " + sql);
        }
        if (sql.toLowerCase(Locale.ROOT).contains("information_schema")) {
            V46_COLUMNS.forEach(c -> result.add(Map.of("column", c)));
        } else if (select.find()) {
            for (Row row : rows) {
                Map<String, Object> cells = new LinkedHashMap<>();
                for (String column : select.group(1).split(",")) {
                    String name = column.strip().replaceAll("^(?:\\w+\\.)?(\\w+)$", "$1").toLowerCase(Locale.ROOT);
                    cells.put(name, switch (name) {
                        case "id" -> row.id();
                        case "keyword" -> row.keyword();
                        case "level" -> row.level().name();
                        default -> throw new IllegalStateException("KeywordTable has no column " + name + ": " + sql);
                    });
                }
                result.add(cells);
            }
        } else {
            throw new IllegalStateException("KeywordTable cannot answer: " + sql);
        }
        try {
            return extractor.extractData(resultSet(result));
        } catch (SQLException e) {
            throw new IllegalStateException(sql, e);
        }
    }

    private static ResultSet resultSet(List<Map<String, Object>> rows) {
        int[] at = {-1};
        boolean[] wasNull = {false};
        List<String> names = rows.isEmpty() ? List.of() : List.copyOf(rows.get(0).keySet());
        ResultSetMetaData meta = proxy(ResultSetMetaData.class, (method, args) -> switch (method.getName()) {
            case "getColumnCount" -> names.size();
            case "getColumnLabel", "getColumnName" -> names.get((int) args[0] - 1);
            default -> throw new IllegalStateException("KeywordTable: ResultSetMetaData." + method.getName());
        });
        return proxy(ResultSet.class, (method, args) -> {
            switch (method.getName()) {
                case "next":
                    return ++at[0] < rows.size();
                case "getMetaData":
                    return meta;
                case "wasNull":
                    return wasNull[0];
                case "findColumn":
                    return names.indexOf(((String) args[0]).toLowerCase(Locale.ROOT)) + 1;
                case "close":
                    return null;
                default:
            }
            if (!method.getName().startsWith("get") || args == null) {
                throw new IllegalStateException("KeywordTable: ResultSet." + method.getName());
            }
            String name = args[0] instanceof Integer i ? names.get(i - 1) : ((String) args[0]).toLowerCase(Locale.ROOT);
            Object value = rows.get(at[0]).get(name);
            wasNull[0] = value == null;
            if (value == null && !names.contains(name)) {
                throw new SQLException("Column '" + name + "' not found.");
            }
            return switch (method.getName()) {
                case "getString" -> value == null ? null : value.toString();
                case "getLong" -> value == null ? 0L : ((Number) value).longValue();
                case "getInt" -> value == null ? 0 : ((Number) value).intValue();
                default -> value;
            };
        });
    }

    private interface Call {
        Object on(Method method, Object[] args) throws Exception;
    }

    private static <T> T proxy(Class<T> type, Call call) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type},
                (self, method, args) -> call.on(method, args)));
    }
}
