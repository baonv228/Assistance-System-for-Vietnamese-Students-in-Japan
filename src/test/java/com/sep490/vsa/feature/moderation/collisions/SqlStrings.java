package com.sep490.vsa.feature.moderation.collisions;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Reads the string literals of MySQL scripts (Flyway migrations, the sample data) without a database, so the keyword
 * collision tool analyses exactly the banned keywords the migrations give the database and counts the Vietnamese
 * text the scripts hold.
 *
 * <p>Lexical rules, as MySQL 8 reads a script in its default SQL mode:
 * <ul>
 *   <li>Strings in single or double quotes are literals (double quotes are identifiers only under ANSI_QUOTES, which
 *       the project does not use). A doubled quote inside stands for one quote ({@code 'it''s'}). Backslash escapes:
 *       {@code \0} NUL, {@code \'}, {@code \"}, {@code \b}, {@code \n}, {@code \r}, {@code \t}, {@code \Z} (Ctrl+Z),
 *       {@code \\}; {@code \%} and {@code \_} keep their backslash (MySQL evaluates them to "\%" and "\_" outside
 *       LIKE patterns); before any other character the backslash is dropped ({@code \q} is "q").</li>
 *   <li>Strings next to each other, with only spaces or comments between them, are one string ({@code 'a' 'b'} =
 *       "ab"), as MySQL concatenates them. A character set introducer ({@code _utf8mb4'…'}) or {@code N'…'} is
 *       dropped and the string kept. Bit literals ({@code b'01'}) are not text.</li>
 *   <li>Hex literals ({@code 0x592074e1babf}, {@code X'…'}, {@code x'…'}; "0x" is case-sensitive as in MySQL,
 *       {@code 0X41} is not one) are not quoted strings, so {@link #literals} leaves them out; {@link #textLiterals}
 *       adds those whose digits are an even number of bytes forming valid UTF-8 (V19 stores its guides and FAQ as
 *       {@code CONVERT(0x… USING utf8mb4)}). An odd number of digits (MySQL pads {@code 0x} with a leading 0 and
 *       refuses {@code X'…'}) or invalid UTF-8 is not text. A hex value counts as a row value too, see
 *       {@link #insertedRows}.</li>
 *   <li>Backtick identifiers ({@code `name`}, {@code ``} inside) are names, not literals.</li>
 *   <li>Comments are skipped: {@code #} and {@code -- } to the end of the line ({@code --} counts only when a space,
 *       a control character or the end of the input follows, as in MySQL, so {@code 1--2} is arithmetic), and
 *       {@code /* … *}{@code /}. Executable comments ({@code /*!40101 … *}{@code /}) and optimizer hints are skipped
 *       like any comment by the text readers, although MySQL runs the first kind; the keyword readers refuse an
 *       executable comment that names the table (see {@link #checkedStatements}).</li>
 *   <li>Statements end at {@code ;}, or at the delimiter a {@code DELIMITER //} line sets (mysql client and Flyway
 *       syntax); a stored routine written without DELIMITER ends after its BEGIN … END, see {@link #statements}.</li>
 *   <li>The text readers ({@link #literals}, {@link #textLiterals}) never throw on broken input: an unterminated
 *       string ends at the end of the input and is returned with what was read; an unterminated comment ends the
 *       input. The keyword readers refuse such a script instead ({@link #checkedStatements}).</li>
 * </ul>
 *
 * <p>On top of the literals, {@link #insertedRows} and {@link #deletedKeywords} read the rows a script adds to or
 * removes from one table, and {@link #rowChanges} lists both in statement order for {@link BannedKeywordSource}.
 * A statement that writes the table in a form these methods cannot read (INSERT … SELECT, an UPDATE of the keyword
 * column, DELETE … LIKE,
 * a stored routine or dynamic SQL naming the table…) throws {@link IllegalArgumentException} naming its line: a
 * keyword silently missed would never be analysed.
 */
public final class SqlStrings {

    private SqlStrings() {
    }

    /**
     * Kinds of tokens; {@link #HEX} is a hex literal that decodes to UTF-8 text (its {@code text}), other hex
     * literals, numbers and other values are {@link #WORD}s, operators single-character {@link #SYMBOL}s,
     * {@link #END} a statement delimiter (its text), {@link #OPEN_COMMENT} a {@code /*} never closed.
     */
    enum Kind { STRING, HEX, WORD, NAME, SYMBOL, END, OPEN_COMMENT }

    /**
     * One token of a script; {@code text} is the decoded value of a string or backtick name; {@code open} marks a
     * string, name, hex literal or comment the input ends inside.
     */
    record Token(Kind kind, String text, int offset, boolean open) {

        Token(Kind kind, String text, int offset) {
            this(kind, text, offset, false);
        }

        boolean isWord(String word) {
            return kind == Kind.WORD && text.equalsIgnoreCase(word);
        }

        boolean isSymbol(char c) {
            return kind == Kind.SYMBOL && text.charAt(0) == c;
        }

        /** A plain or backtick-quoted identifier. */
        boolean isName() {
            return kind == Kind.WORD || kind == Kind.NAME;
        }

        /** A quoted string or a hex literal holding UTF-8 text. */
        boolean isText() {
            return kind == Kind.STRING || kind == Kind.HEX;
        }
    }

    /** How a statement changes the rows of the table {@link #rowChanges} was asked about. */
    enum Op { INSERT, DELETE, DELETE_ALL }

    /**
     * One statement's change: the keywords (values of the asked column) it inserts or deletes, in order; empty for
     * {@link Op#DELETE_ALL}. {@code line} is the 1-based line of the statement's first token.
     */
    record RowChange(Op op, List<String> keywords, int line) {
    }

    /** One value of an INSERT row: its string literals, and the text when the value is exactly one literal. */
    private record Value(String plain, List<String> literals) {
    }

    private record Insert(List<String> columns, List<List<Value>> rows) {
    }

    private record TableRef(String name, int next) {
    }

    private static final Set<String> INSERT_MODIFIERS = Set.of("LOW_PRIORITY", "DELAYED", "HIGH_PRIORITY", "IGNORE");
    private static final Set<String> DELETE_MODIFIERS = Set.of("LOW_PRIORITY", "QUICK", "IGNORE");
    private static final Set<String> AFTER_DELETE_TABLE = Set.of("WHERE", "PARTITION", "ORDER", "LIMIT", "USING");

    // ---------------------------------------------------------------- public API

    /** The string literals of a script in order (see the class comment for the rules). Never throws. */
    public static List<String> literals(String sql) {
        return tokens(sql).stream().filter(t -> t.kind() == Kind.STRING).map(Token::text).toList();
    }

    /**
     * The text a script holds, in source order: the quoted strings of {@link #literals} and the hex literals that
     * decode to UTF-8 text ({@code CONVERT(0x592074e1babf USING utf8mb4)} gives "Y tế"). Never throws.
     */
    public static List<String> textLiterals(String sql) {
        return tokens(sql).stream().filter(Token::isText).map(Token::text).toList();
    }

    /**
     * For every {@code INSERT [IGNORE] INTO table [(columns)] VALUES (…), (…);} (also REPLACE, {@code VALUE},
     * {@code ROW(…)}, the {@code SET column = …} form, a {@code schema.} prefix and backticks) whose table is
     * {@code table} (case ignored, the whole name: {@code banned_keywords_archive} is another table), each row's
     * text literals in order ({@link #textLiterals}: quoted strings and hex literals holding UTF-8 text), values at
     * any depth ({@code LOWER('X')} gives "X"); literals after the rows ({@code ON DUPLICATE KEY UPDATE}) are not
     * part of them. Other statements are ignored.
     *
     * @throws IllegalArgumentException for an INSERT into that table whose rows cannot be read (INSERT … SELECT,
     *                                  INSERT … TABLE), and for the scripts {@link #checkedStatements} refuses
     */
    public static List<List<String>> insertedRows(String sql, String table) {
        List<List<String>> rows = new ArrayList<>();
        for (List<Token> statement : checkedStatements(sql, table)) {
            Insert insert = insert(statement, table, sql);
            if (insert == null) {
                continue;
            }
            for (List<Value> row : insert.rows()) {
                rows.add(row.stream().flatMap(v -> v.literals().stream()).toList());
            }
        }
        return rows;
    }

    /**
     * The values removed by {@code DELETE FROM table [[AS] alias] WHERE column = '…'}, {@code '…' = column},
     * {@code column IN ('…', …)} and OR combinations of these (column optionally qualified), in order, for every
     * such statement on {@code table} (case ignored). TRUNCATE and DROP TABLE are not read here (see
     * {@link #rowChanges}).
     *
     * @throws IllegalArgumentException for a DELETE on that table whose removed values cannot be named: no WHERE,
     *                                  another condition (LIKE, another column, AND), ORDER BY / LIMIT, several
     *                                  tables; and for the scripts {@link #checkedStatements} refuses
     */
    public static List<String> deletedKeywords(String sql, String table, String column) {
        List<String> deleted = new ArrayList<>();
        for (List<Token> statement : checkedStatements(sql, table)) {
            if (!statement.get(0).isWord("DELETE")) {
                continue;
            }
            RowChange change = delete(statement, table, column, sql);
            if (change == null) {
                continue;
            }
            if (change.op() == Op.DELETE_ALL) {
                throw unreadable(sql, statement, "deletes every row of " + table);
            }
            deleted.addAll(change.keywords());
        }
        return deleted;
    }

    // ---------------------------------------------------------------- row changes for BannedKeywordSource

    /**
     * The changes a script makes to the values of {@code column} in {@code table}, in statement order: INSERT
     * (value of that column in each row: the position in the column list, or the row's first string literal when
     * the statement has no column list), DELETE (as {@link #deletedKeywords}), DELETE_ALL (TRUNCATE, DROP TABLE,
     * DELETE without WHERE). An UPDATE whose SET list leaves {@code column} alone ({@code SET created_by = NULL})
     * changes nothing; {@code WITH … UPDATE} and {@code WITH … DELETE} are read as the UPDATE or DELETE.
     *
     * @throws IllegalArgumentException for a statement writing the table that cannot be read: the forms refused by
     *                                  {@link #insertedRows} and {@link #deletedKeywords}, an inserted value that is
     *                                  not plain text (a quoted string, a hex literal holding UTF-8,
     *                                  {@code CONVERT(… USING charset)} of one; not NULL, CONCAT…), an UPDATE that
     *                                  assigns {@code column} (in a multi-table UPDATE: a column of that name in any
     *                                  of its tables) or a target that is not a plain name, ON DUPLICATE KEY UPDATE
     *                                  assigning {@code column}, REPLACE without a column list or with a column other
     *                                  than {@code column} (it may delete another keyword's row through the id),
     *                                  RENAME TABLE and ALTER TABLE … RENAME naming the table (renaming it away, renaming
     *                                  another table into it, renaming a column), CREATE TABLE … SELECT / TABLE /
     *                                  VALUES, CREATE TEMPORARY TABLE of it, ON DELETE CASCADE in its CREATE or ALTER
     *                                  TABLE, CREATE or ALTER VIEW over it, LOAD DATA; and the scripts
     *                                  {@link #checkedStatements} refuses
     */
    static List<RowChange> rowChanges(String sql, String table, String column) {
        List<RowChange> changes = new ArrayList<>();
        for (List<Token> statement : checkedStatements(sql, table)) {
            RowChange change = change(statement, table, column, sql);
            if (change != null) {
                changes.add(change);
            }
        }
        return changes;
    }

    /**
     * The statements of a script whose rows of {@code table} are to be read, refusing (IllegalArgumentException
     * naming the line) what this reader cannot place, rather than reading past a keyword:
     * <ul>
     *   <li>a string, backtick name, hex literal or {@code /*} comment the input ends inside (MySQL would refuse the
     *       script; reading on would swallow whatever follows);</li>
     *   <li>a stored procedure, function, trigger or event that names the table anywhere in its definition, as a name
     *       or inside a string (its body runs when called, fired or scheduled, which a reader of statements cannot
     *       follow; one that only reads the table is refused too);</li>
     *   <li>a {@code CALL} naming the table in its arguments (a CALL of a routine that does not name it is ignored:
     *       routines defined in migrations are checked where they are defined);</li>
     *   <li>in a script holding a {@code PREPARE}, any string naming the table (dynamic SQL such as
     *       {@code SET @s = 'INSERT INTO banned_keywords …'; PREPARE s FROM @s;}). A name assembled from pieces
     *       ({@code CONCAT('banned', '_keywords')}) is not recognised;</li>
     *   <li>an executable comment ({@code /*! … *}{@code /}, {@code /*!80000 … *}{@code /}) naming the table: MySQL
     *       runs its body (only when the server is at least that version), Flyway passes it through;</li>
     *   <li>{@code SET sql_mode} with ANSI or ANSI_QUOTES, also inside an executable comment, whatever the script
     *       names: double-quoted strings become names, in this script and in the migrations after it on Flyway's
     *       connection;</li>
     *   <li>a Flyway placeholder {@code ${…}} in a statement naming the table, or in one of its strings.</li>
     * </ul>
     * DDL on the table (CREATE TABLE, ALTER TABLE … MODIFY / COLLATE) is fine. "Names the table" = the whole name,
     * case ignored ({@code banned_keywords_archive} is another table).
     */
    static List<List<Token>> checkedStatements(String sql, String table) {
        List<Executable> executables = new ArrayList<>();
        List<Token> tokens = tokens(sql, executables);
        Pattern named = namePattern(table);
        for (Executable e : executables) {
            if (named.matcher(e.body()).find()) {
                throw unreadableAt(sql, e.offset(), "an executable comment /*! … */ naming " + table
                        + ", which MySQL runs");
            }
            String body = e.body().replaceFirst("^\\d{5,6}", "");
            for (List<Token> st : statements(tokens(body))) {
                if (setsAnsiQuotes(st)) {
                    throw unreadableAt(sql, e.offset(), "an executable comment setting sql_mode with ANSI_QUOTES");
                }
            }
        }
        for (Token t : tokens) {
            if (t.open()) {
                String what = switch (t.kind()) {
                    case STRING -> "a string";
                    case NAME -> "a backtick name";
                    case OPEN_COMMENT -> "a /* comment";
                    default -> "a hex or bit literal";
                };
                throw unreadableAt(sql, t.offset(), what + " that is never closed");
            }
        }
        List<List<Token>> statements = statements(tokens);
        boolean prepares = statements.stream().anyMatch(st -> st.get(0).isWord("PREPARE"));
        for (List<Token> st : statements) {
            if (setsAnsiQuotes(st)) {
                // double quotes then make names, not strings, here and in the migrations after it (Flyway keeps the
                // connection and does not restore sql_mode), so the strings read here would be wrong
                throw unreadable(sql, st, "SET sql_mode with ANSI_QUOTES");
            }
            if (namesTable(st, table, named) && hasPlaceholder(st)) {
                throw unreadable(sql, st, "a Flyway placeholder ${…} in a statement naming " + table);
            }
            if (isRoutine(st) && namesTable(st, table, named)) {
                throw unreadable(sql, st, "a stored procedure, function, trigger or event that names " + table);
            }
            if (st.get(0).isWord("CALL") && namesTable(st, table, named)) {
                throw unreadable(sql, st, "a CALL that names " + table);
            }
            if (prepares) {
                for (Token t : st) {
                    if (t.isText() && named.matcher(t.text()).find()) {
                        throw unreadableAt(sql, t.offset(), "a string naming " + table
                                + " in a script with PREPARE (dynamic SQL)");
                    }
                }
            }
        }
        return statements;
    }

    /** The table name as a whole word, case ignored. */
    private static Pattern namePattern(String table) {
        return Pattern.compile("(?<![\\p{L}\\p{N}_$])" + Pattern.quote(table) + "(?![\\p{L}\\p{N}_$])",
                Pattern.CASE_INSENSITIVE);
    }

    /** The statement names the table: as a (backtick) name, or inside a string or hex text. */
    private static boolean namesTable(List<Token> st, String table, Pattern named) {
        return mentions(st, table) || st.stream().anyMatch(t -> t.isText() && named.matcher(t.text()).find());
    }

    private static RowChange change(List<Token> st, String table, String column, String sql) {
        Token first = st.get(0);
        if (first.isWord("WITH")) {
            // WITH … UPDATE / DELETE: the statement after the common table expressions decides (WITH … SELECT reads)
            int main = afterCommonTableExpressions(st);
            return main > 0 && (st.get(main).isWord("UPDATE") || st.get(main).isWord("DELETE"))
                    ? change(st.subList(main, st.size()), table, column, sql) : null;
        }
        if (first.isWord("CREATE") || first.isWord("ALTER")) {
            if (definesView(st) && mentions(st, table)) {
                // INSERT, UPDATE and DELETE through an updatable view write the table under another name
                throw unreadable(sql, st, "a view over " + table);
            }
            CreatedTable created = first.isWord("CREATE") ? createdTable(st) : null;
            if (created != null && created.name().equalsIgnoreCase(table)) {
                if (created.temporary()) {
                    throw unreadable(sql, st, "CREATE TEMPORARY TABLE " + table
                            + ", which hides the table from the statements after it");
                }
                if (fillsCreatedTable(st, created.next())) {
                    throw unreadable(sql, st, "CREATE TABLE " + table + " … SELECT");
                }
            }
            boolean ours = created != null ? created.name().equalsIgnoreCase(table)
                    : first.isWord("ALTER") && altersTable(st, table);
            if (ours && hasPhrase(st, "ON", "DELETE", "CASCADE")) {
                // a DELETE in the referenced table would then remove keywords without naming banned_keywords
                throw unreadable(sql, st, "ON DELETE CASCADE on " + table);
            }
        }
        if (first.isWord("INSERT") || first.isWord("REPLACE")) {
            Insert insert = insert(st, table, sql);
            if (insert == null) {
                return null;
            }
            if (first.isWord("REPLACE")
                    && (insert.columns().isEmpty() || insert.columns().stream().anyMatch(c -> !c.equalsIgnoreCase(column)))) {
                // REPLACE deletes every row that clashes on any unique column: with an id (or no column list) that can
                // be the row of another keyword
                throw unreadable(sql, st, "REPLACE into " + table + " with columns other than " + column);
            }
            int onDuplicate = afterOnDuplicateKeyUpdate(st);
            if (onDuplicate > 0 && setsColumn(assignedColumns(st, onDuplicate, Set.of()), column)) {
                throw unreadable(sql, st, "INSERT … ON DUPLICATE KEY UPDATE that sets " + column);
            }
            return new RowChange(Op.INSERT, insertedValues(insert, column, st, sql), line(sql, first.offset()));
        }
        if (first.isWord("DELETE")) {
            return delete(st, table, column, sql);
        }
        if (first.isWord("TRUNCATE")) {
            int p = st.size() > 1 && st.get(1).isWord("TABLE") ? 2 : 1;
            TableRef ref = tableName(st, p);
            return ref != null && ref.name().equalsIgnoreCase(table)
                    ? new RowChange(Op.DELETE_ALL, List.of(), line(sql, first.offset())) : null;
        }
        if (first.isWord("DROP") && st.size() > 1 && st.get(1).isWord("TABLE")) {
            return mentions(st, table) ? new RowChange(Op.DELETE_ALL, List.of(), line(sql, first.offset())) : null;
        }
        if (first.isWord("UPDATE") && mentionsBefore(st, table, "SET")) {
            // only the keyword column changes the list: SET created_by = NULL leaves it alone. In a multi-table UPDATE
            // any assignment to a column of that name is refused, whichever table it belongs to.
            int set = depthZeroWord(st, "SET");
            if (set < 0 || setsColumn(assignedColumns(st, set + 1, UPDATE_STOPS), column)) {
                throw unreadable(sql, st, "UPDATE of " + table + " that sets " + column);
            }
            return null;
        }
        if (first.isWord("RENAME") && mentions(st, table)) {
            throw unreadable(sql, st, "RENAME of " + table);
        }
        if (first.isWord("ALTER") && hasWord(st, "TABLE") && hasWord(st, "RENAME") && mentions(st, table)) {
            // renames the table away, renames another table into it (ALTER TABLE kw_new RENAME TO banned_keywords)
            // or renames one of its columns
            throw unreadable(sql, st, "ALTER TABLE … RENAME naming " + table);
        }
        if (first.isWord("LOAD") && mentions(st, table)) {
            throw unreadable(sql, st, "LOAD DATA into " + table);
        }
        return null;
    }

    private static List<String> insertedValues(Insert insert, String column, List<Token> st, String sql) {
        int index = -1;
        for (int i = 0; i < insert.columns().size(); i++) {
            if (insert.columns().get(i).equalsIgnoreCase(column)) {
                index = i;
            }
        }
        if (!insert.columns().isEmpty() && index < 0) {
            throw unreadable(sql, st, "INSERT without a " + column + " column");
        }
        List<String> values = new ArrayList<>();
        for (List<Value> row : insert.rows()) {
            String value;
            if (index >= 0) {
                value = index < row.size() ? row.get(index).plain() : null;
            } else {
                value = row.stream().flatMap(v -> v.literals().stream()).findFirst().orElse(null);
            }
            if (value == null) {
                throw unreadable(sql, st, "a " + column + " value that is not plain text");
            }
            values.add(value);
        }
        return values;
    }

    // ---------------------------------------------------------------- INSERT

    /** The INSERT/REPLACE statement into {@code table}, or null when the statement is anything else. */
    private static Insert insert(List<Token> st, String table, String sql) {
        if (!st.get(0).isWord("INSERT") && !st.get(0).isWord("REPLACE")) {
            return null;
        }
        int p = 1;
        while (p < st.size() && st.get(p).kind() == Kind.WORD
                && INSERT_MODIFIERS.contains(st.get(p).text().toUpperCase())) {
            p++;
        }
        if (p < st.size() && st.get(p).isWord("INTO")) {
            p++;
        }
        TableRef ref = tableName(st, p);
        if (ref == null || !ref.name().equalsIgnoreCase(table)) {
            return null;
        }
        p = ref.next();
        if (p < st.size() && st.get(p).isWord("PARTITION")) {
            p = skipParens(st, p + 1);
        }
        List<String> columns = new ArrayList<>();
        if (p < st.size() && st.get(p).isSymbol('(')) {
            Token next = p + 1 < st.size() ? st.get(p + 1) : null;
            if (next != null && (next.isWord("SELECT") || next.isWord("WITH") || next.isWord("TABLE")
                    || next.isSymbol('('))) {
                throw unreadable(sql, st, "INSERT … SELECT into " + table);
            }
            p = columnList(st, p + 1, columns);
        }
        if (p >= st.size()) {
            return new Insert(columns, List.of());
        }
        Token keyword = st.get(p);
        if (keyword.isWord("VALUES") || keyword.isWord("VALUE")) {
            return new Insert(columns, rows(st, p + 1));
        }
        if (keyword.isWord("SET")) {
            columns.clear();
            return new Insert(columns, List.of(assignments(st, p + 1, columns)));
        }
        throw unreadable(sql, st, "INSERT … " + keyword.text() + " into " + table);
    }

    /** Reads {@code name, name, …)} into {@code columns}; returns the index after the closing parenthesis. */
    private static int columnList(List<Token> st, int p, List<String> columns) {
        String last = null;
        for (; p < st.size(); p++) {
            Token t = st.get(p);
            if (t.isSymbol(')') || t.isSymbol(',')) {
                if (last != null) {
                    columns.add(last);
                }
                last = null;
                if (t.isSymbol(')')) {
                    return p + 1;
                }
            } else if (t.isName()) {
                last = t.text(); // "t.keyword" keeps the last part
            }
        }
        if (last != null) {
            columns.add(last);
        }
        return p;
    }

    /** Rows {@code (…), ROW(…), …} from {@code p}; stops after the last row, or at the end of the statement. */
    private static List<List<Value>> rows(List<Token> st, int p) {
        List<List<Value>> rows = new ArrayList<>();
        while (p < st.size()) {
            if (st.get(p).isWord("ROW")) {
                p++;
            }
            if (p >= st.size() || !st.get(p).isSymbol('(')) {
                break;
            }
            List<Value> row = new ArrayList<>();
            List<Token> current = new ArrayList<>();
            int depth = 0;
            p++;
            for (; p < st.size(); p++) {
                Token t = st.get(p);
                if (depth == 0 && (t.isSymbol(',') || t.isSymbol(')'))) {
                    if (!current.isEmpty() || !row.isEmpty() || t.isSymbol(',')) {
                        row.add(value(current));
                    }
                    current = new ArrayList<>();
                    if (t.isSymbol(')')) {
                        break;
                    }
                    continue;
                }
                if (t.isSymbol('(')) {
                    depth++;
                } else if (t.isSymbol(')')) {
                    depth--;
                }
                current.add(t);
            }
            if (p >= st.size() && !current.isEmpty()) {
                row.add(value(current)); // unterminated row at the end of the input
            }
            rows.add(row);
            p++;
            if (p < st.size() && st.get(p).isSymbol(',')) {
                p++;
                continue;
            }
            break;
        }
        return rows;
    }

    /** The {@code SET a = …, b = …} form as one row; the assigned names go to {@code columns}. */
    private static List<Value> assignments(List<Token> st, int p, List<String> columns) {
        List<Value> row = new ArrayList<>();
        int depth = 0;
        String name = null;
        List<Token> current = null;
        for (; p < st.size(); p++) {
            Token t = st.get(p);
            if (current == null) {
                if (t.isSymbol('=')) {
                    columns.add(name == null ? "" : name);
                    current = new ArrayList<>();
                } else if (t.isName()) {
                    name = t.text(); // "t.col" keeps the last part
                }
                continue;
            }
            if (depth == 0 && (t.isSymbol(',') || t.isWord("ON") || t.isWord("AS"))) {
                row.add(value(current));
                current = null;
                name = null;
                if (t.isSymbol(',')) {
                    continue;
                }
                break; // ON DUPLICATE KEY UPDATE, row alias
            }
            if (t.isSymbol('(')) {
                depth++;
            } else if (t.isSymbol(')')) {
                depth--;
            }
            current.add(t);
        }
        if (current != null) {
            row.add(value(current));
        }
        return row;
    }

    private static Value value(List<Token> tokens) {
        List<String> literals = tokens.stream().filter(Token::isText).map(Token::text).toList();
        return new Value(plainText(tokens), literals);
    }

    /**
     * The text of a value that is plain text: one quoted string or hex literal, {@code _charset 0x…}, or
     * {@code CONVERT(<one of these> USING charset)}; null for anything else.
     */
    private static String plainText(List<Token> tokens) {
        int n = tokens.size();
        if (n == 1 && tokens.get(0).isText()) {
            return tokens.get(0).text();
        }
        if (n == 2 && tokens.get(0).kind() == Kind.WORD && tokens.get(0).text().startsWith("_")
                && tokens.get(1).kind() == Kind.HEX) {
            return tokens.get(1).text();
        }
        if (n >= 6 && tokens.get(0).isWord("CONVERT") && tokens.get(1).isSymbol('(')
                && tokens.get(n - 3).isWord("USING") && tokens.get(n - 2).kind() == Kind.WORD
                && tokens.get(n - 1).isSymbol(')')) {
            return plainText(tokens.subList(2, n - 3));
        }
        return null;
    }

    // ---------------------------------------------------------------- DELETE

    /** The DELETE statement's change to {@code table}, or null when it deletes from another table. */
    private static RowChange delete(List<Token> st, String table, String column, String sql) {
        int line = line(sql, st.get(0).offset());
        int p = 1;
        while (p < st.size() && st.get(p).kind() == Kind.WORD
                && DELETE_MODIFIERS.contains(st.get(p).text().toUpperCase())) {
            p++;
        }
        if (p >= st.size() || !st.get(p).isWord("FROM")) {
            if (mentions(st, table)) {
                throw unreadable(sql, st, "multi-table DELETE on " + table);
            }
            return null;
        }
        TableRef ref = tableName(st, p + 1);
        if (ref == null || !ref.name().equalsIgnoreCase(table)) {
            if (mentions(st, table) && hasWord(st, "USING")) {
                throw unreadable(sql, st, "multi-table DELETE on " + table);
            }
            return null;
        }
        p = ref.next();
        if (p < st.size() && st.get(p).isSymbol(',')) {
            throw unreadable(sql, st, "multi-table DELETE on " + table);
        }
        if (p < st.size() && st.get(p).isWord("AS")) {
            p += 2;
        } else if (p < st.size() && st.get(p).isName()
                && !AFTER_DELETE_TABLE.contains(st.get(p).text().toUpperCase())) {
            p++; // alias
        }
        if (p < st.size() && st.get(p).isWord("PARTITION")) {
            p = skipParens(st, p + 1);
        }
        if (p >= st.size()) {
            return new RowChange(Op.DELETE_ALL, List.of(), line);
        }
        if (!st.get(p).isWord("WHERE")) {
            throw unreadable(sql, st, "DELETE on " + table + " with " + st.get(p).text());
        }
        List<Token> condition = st.subList(p + 1, st.size());
        if (condition.stream().anyMatch(t -> t.isWord("ORDER") || t.isWord("LIMIT") || t.isWord("USING"))) {
            throw unreadable(sql, st, "DELETE on " + table + " with ORDER BY, LIMIT or USING");
        }
        List<String> values = new ArrayList<>();
        if (!readCondition(condition, column, values)) {
            throw unreadable(sql, st, "DELETE on " + table + " with a condition other than " + column
                    + " = '…' or " + column + " IN (…)");
        }
        return new RowChange(Op.DELETE, values, line);
    }

    /** Reads ORs (at any parenthesis depth) of the terms {@link #readTerm} knows; false for anything else. */
    private static boolean readCondition(List<Token> condition, String column, List<String> values) {
        List<Token> unwrapped = unwrap(condition);
        List<List<Token>> terms = splitOr(unwrapped);
        if (terms.size() == 1) {
            return readTerm(unwrapped, column, values);
        }
        for (List<Token> term : terms) {
            if (!readCondition(term, column, values)) {
                return false;
            }
        }
        return true;
    }

    /** Splits a condition at its top-level ORs. */
    private static List<List<Token>> splitOr(List<Token> condition) {
        List<List<Token>> terms = new ArrayList<>();
        int depth = 0;
        int start = 0;
        for (int i = 0; i < condition.size(); i++) {
            Token t = condition.get(i);
            if (t.isSymbol('(')) {
                depth++;
            } else if (t.isSymbol(')')) {
                depth--;
            } else if (depth == 0 && t.isWord("OR")) {
                terms.add(condition.subList(start, i));
                start = i + 1;
            }
        }
        terms.add(condition.subList(start, condition.size()));
        return terms;
    }

    /** Drops parentheses wrapped around the whole of {@code tokens}. */
    private static List<Token> unwrap(List<Token> tokens) {
        while (tokens.size() >= 2 && tokens.get(0).isSymbol('(') && tokens.get(tokens.size() - 1).isSymbol(')')
                && skipParens(tokens, 0) == tokens.size()) {
            tokens = tokens.subList(1, tokens.size() - 1);
        }
        return tokens;
    }

    /** {@code [q.]column = 'v'}, {@code 'v' = [q.]column} or {@code [q.]column IN ('v', …)}; false otherwise. */
    private static boolean readTerm(List<Token> term, String column, List<String> values) {
        int afterColumn = columnRef(term, 0, column);
        if (afterColumn > 0 && afterColumn + 2 == term.size() && term.get(afterColumn).isSymbol('=')
                && term.get(afterColumn + 1).isText()) {
            values.add(term.get(afterColumn + 1).text());
            return true;
        }
        if (term.size() >= 3 && term.get(0).isText() && term.get(1).isSymbol('=')
                && columnRef(term, 2, column) == term.size()) {
            values.add(term.get(0).text());
            return true;
        }
        if (afterColumn > 0 && afterColumn + 1 < term.size() && term.get(afterColumn).isWord("IN")
                && term.get(afterColumn + 1).isSymbol('(') && term.get(term.size() - 1).isSymbol(')')) {
            List<Token> list = term.subList(afterColumn + 2, term.size() - 1);
            List<String> found = new ArrayList<>();
            for (int i = 0; i < list.size(); i++) {
                boolean expectString = i % 2 == 0;
                Token t = list.get(i);
                if (expectString ? !t.isText() : !t.isSymbol(',')) {
                    return false;
                }
                if (expectString) {
                    found.add(t.text());
                }
            }
            if (found.isEmpty() || list.size() % 2 == 0) {
                return false;
            }
            values.addAll(found);
            return true;
        }
        return false;
    }

    /** The index after {@code column} or {@code qualifier.column} at {@code p}, or -1. */
    private static int columnRef(List<Token> tokens, int p, String column) {
        if (p + 2 < tokens.size() && tokens.get(p).isName() && tokens.get(p + 1).isSymbol('.')
                && tokens.get(p + 2).isName() && tokens.get(p + 2).text().equalsIgnoreCase(column)) {
            return p + 3;
        }
        if (p < tokens.size() && tokens.get(p).isName() && tokens.get(p).text().equalsIgnoreCase(column)) {
            return p + 1;
        }
        return -1;
    }

    // ---------------------------------------------------------------- statements and names

    /** {@code name} or {@code schema.name} at {@code p}, or null. */
    private static TableRef tableName(List<Token> st, int p) {
        if (p >= st.size() || !st.get(p).isName()) {
            return null;
        }
        if (p + 2 < st.size() && st.get(p + 1).isSymbol('.') && st.get(p + 2).isName()) {
            return new TableRef(st.get(p + 2).text(), p + 3);
        }
        return new TableRef(st.get(p).text(), p + 1);
    }

    /** The index after the parenthesised group starting at {@code p} (or {@code p} when none starts there). */
    private static int skipParens(List<Token> tokens, int p) {
        if (p >= tokens.size() || !tokens.get(p).isSymbol('(')) {
            return p;
        }
        int depth = 0;
        for (; p < tokens.size(); p++) {
            if (tokens.get(p).isSymbol('(')) {
                depth++;
            } else if (tokens.get(p).isSymbol(')') && --depth == 0) {
                return p + 1;
            }
        }
        return p;
    }

    private static boolean mentions(List<Token> st, String table) {
        return st.stream().anyMatch(t -> t.isName() && t.text().equalsIgnoreCase(table));
    }

    private static boolean mentionsBefore(List<Token> st, String table, String word) {
        for (Token t : st) {
            if (t.isWord(word)) {
                return false;
            }
            if (t.isName() && t.text().equalsIgnoreCase(table)) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasWord(List<Token> st, String word) {
        return st.stream().anyMatch(t -> t.isWord(word));
    }

    /** Words that end the SET list of an UPDATE. */
    private static final Set<String> UPDATE_STOPS = Set.of("WHERE", "ORDER", "LIMIT");

    /** The index of the first {@code word} outside parentheses, or -1. */
    private static int depthZeroWord(List<Token> st, String word) {
        int depth = 0;
        for (int i = 0; i < st.size(); i++) {
            Token t = st.get(i);
            if (t.isSymbol('(')) {
                depth++;
            } else if (t.isSymbol(')')) {
                depth--;
            } else if (depth == 0 && t.isWord(word)) {
                return i;
            }
        }
        return -1;
    }

    /**
     * The columns assigned in {@code a = …, t.b = …, `c` = …} from {@code p} up to the end or a {@code stops} word
     * outside parentheses: the last part of each target name, or "" for a target that is not a plain name.
     */
    private static List<String> assignedColumns(List<Token> st, int p, Set<String> stops) {
        List<String> columns = new ArrayList<>();
        int depth = 0;
        boolean target = true;
        String name = null;
        for (; p < st.size(); p++) {
            Token t = st.get(p);
            if (t.isSymbol('(')) {
                depth++;
                name = target ? "" : name; // "(a) = …" is no plain column
                continue;
            }
            if (t.isSymbol(')')) {
                depth--;
                continue;
            }
            if (depth > 0) {
                continue;
            }
            if (t.kind() == Kind.WORD && stops.contains(t.text().toUpperCase(Locale.ROOT))) {
                break;
            }
            if (target) {
                if (t.isSymbol('=')) {
                    columns.add(name == null ? "" : name);
                    target = false;
                } else if (t.isName() && !"".equals(name)) {
                    name = t.text(); // "t.col" keeps the last part
                }
            } else if (t.isSymbol(',')) {
                target = true;
                name = null;
            }
        }
        if (target && name != null) {
            columns.add(""); // a target without "=": not an assignment this reader knows
        }
        return columns;
    }

    /** No assignment at all, one to {@code column}, or one whose target is not a plain name. */
    private static boolean setsColumn(List<String> assigned, String column) {
        return assigned.isEmpty() || assigned.stream().anyMatch(c -> c.isEmpty() || c.equalsIgnoreCase(column));
    }

    /** The index after {@code ON DUPLICATE KEY UPDATE} outside parentheses, or -1. */
    private static int afterOnDuplicateKeyUpdate(List<Token> st) {
        int depth = 0;
        for (int i = 0; i + 3 < st.size(); i++) {
            Token t = st.get(i);
            if (t.isSymbol('(')) {
                depth++;
            } else if (t.isSymbol(')')) {
                depth--;
            } else if (depth == 0 && t.isWord("ON") && st.get(i + 1).isWord("DUPLICATE") && st.get(i + 2).isWord("KEY")
                    && st.get(i + 3).isWord("UPDATE")) {
                return i + 4;
            }
        }
        return -1;
    }

    /**
     * The index of the statement that follows {@code WITH [RECURSIVE] name [(…)] AS (…), …}: the first word outside
     * parentheses after the last {@code AS (…)}, or -1.
     */
    private static int afterCommonTableExpressions(List<Token> st) {
        int p = 1;
        while (p < st.size()) {
            int as = p;
            while (as < st.size() && !(st.get(as).isWord("AS") && as + 1 < st.size() && st.get(as + 1).isSymbol('('))) {
                as = st.get(as).isSymbol('(') ? skipParens(st, as) : as + 1;
            }
            if (as >= st.size()) {
                return -1;
            }
            p = skipParens(st, as + 1);
            if (p < st.size() && st.get(p).isSymbol(',')) {
                p++;
                continue;
            }
            return p < st.size() && st.get(p).kind() == Kind.WORD ? p : -1;
        }
        return -1;
    }

    /** The table a {@code CREATE [TEMPORARY] TABLE [IF NOT EXISTS] name …} statement creates. */
    private record CreatedTable(String name, boolean temporary, int next) {
    }

    private static CreatedTable createdTable(List<Token> st) {
        int p = 1;
        boolean temporary = p < st.size() && st.get(p).isWord("TEMPORARY");
        if (temporary) {
            p++;
        }
        if (p >= st.size() || !st.get(p).isWord("TABLE")) {
            return null;
        }
        p++;
        if (p + 2 < st.size() && st.get(p).isWord("IF") && st.get(p + 1).isWord("NOT") && st.get(p + 2).isWord("EXISTS")) {
            p += 3;
        }
        TableRef ref = tableName(st, p);
        return ref == null ? null : new CreatedTable(ref.name(), temporary, ref.next());
    }

    /** A created table that gets rows: {@code … SELECT …} anywhere, or {@code TABLE} / {@code VALUES} after it. */
    private static boolean fillsCreatedTable(List<Token> st, int afterName) {
        if (hasWord(st, "SELECT")) {
            return true;
        }
        int depth = 0;
        for (int i = afterName; i < st.size(); i++) {
            Token t = st.get(i);
            if (t.isSymbol('(')) {
                depth++;
            } else if (t.isSymbol(')')) {
                depth--;
            } else if (depth == 0 && (t.isWord("TABLE") || t.isWord("VALUES"))) {
                return true;
            }
        }
        return false;
    }

    /** {@code CREATE|ALTER [OR REPLACE] [ALGORITHM = …] [DEFINER = …] [SQL SECURITY …] VIEW …}. */
    private static boolean definesView(List<Token> st) {
        for (int i = 1; i < st.size() && i < 16; i++) {
            Token t = st.get(i);
            if (t.isSymbol('(')) {
                return false;
            }
            if (t.isWord("VIEW")) {
                return true;
            }
            if (t.kind() == Kind.WORD && (ROUTINES.contains(t.text().toUpperCase(Locale.ROOT))
                    || t.isWord("TABLE") || t.isWord("INDEX") || t.isWord("DATABASE") || t.isWord("SCHEMA"))) {
                return false;
            }
        }
        return false;
    }

    /** {@code ALTER [ONLINE] [IGNORE] TABLE table …}. */
    private static boolean altersTable(List<Token> st, String table) {
        for (int i = 1; i < st.size() && i < 4; i++) {
            if (st.get(i).isWord("TABLE")) {
                TableRef ref = tableName(st, i + 1);
                return ref != null && ref.name().equalsIgnoreCase(table);
            }
        }
        return false;
    }

    /** The words one after another, case ignored. */
    private static boolean hasPhrase(List<Token> st, String... words) {
        for (int i = 0; i + words.length <= st.size(); i++) {
            int k = 0;
            while (k < words.length && st.get(i + k).isWord(words[k])) {
                k++;
            }
            if (k == words.length) {
                return true;
            }
        }
        return false;
    }

    /**
     * A Flyway placeholder: {@code ${…}} in the statement or in one of its strings. Flyway replaces it before MySQL
     * reads the statement, so names and texts read here are not the ones the database gets.
     */
    private static boolean hasPlaceholder(List<Token> st) {
        for (int i = 0; i < st.size(); i++) {
            Token t = st.get(i);
            if (t.kind() == Kind.STRING && t.text().contains("${")) {
                return true;
            }
            if (t.kind() == Kind.WORD && t.text().endsWith("$") && i + 1 < st.size() && st.get(i + 1).isSymbol('{')
                    && st.get(i + 1).offset() == t.offset() + t.text().length()) {
                return true;
            }
        }
        return false;
    }

    private static final Pattern ANSI_MODE = Pattern.compile("(?<![A-Za-z_])ANSI(?:_QUOTES)?(?![A-Za-z_])",
            Pattern.CASE_INSENSITIVE);

    /** {@code SET [SESSION|GLOBAL|@@…] sql_mode = …} with ANSI or ANSI_QUOTES in its value. */
    private static boolean setsAnsiQuotes(List<Token> st) {
        return st.get(0).isWord("SET") && st.stream().anyMatch(t -> t.isWord("sql_mode"))
                && st.stream().anyMatch(t -> (t.kind() == Kind.STRING || t.kind() == Kind.WORD)
                        && ANSI_MODE.matcher(t.text()).find());
    }

    /**
     * Whether a script names {@code table} outside comments: as a (backtick) name, inside a string or hex text, or in
     * an executable comment {@code /*! … *}{@code /}, which MySQL runs. Whole name, case ignored.
     */
    static boolean namesTable(String sql, String table) {
        List<Executable> executables = new ArrayList<>();
        List<Token> tokens = tokens(sql, executables);
        Pattern named = namePattern(table);
        return namesTable(tokens, table, named) || executables.stream().anyMatch(e -> named.matcher(e.body()).find());
    }

    private static IllegalArgumentException unreadable(String sql, List<Token> st, String what) {
        return unreadableAt(sql, st.get(0).offset(), what);
    }

    private static IllegalArgumentException unreadableAt(String sql, int offset, String what) {
        return new IllegalArgumentException("Cannot read the rows of the statement at line " + line(sql, offset)
                + " (" + what + "); extend SqlStrings rather than miss a keyword");
    }

    private static int line(String sql, int offset) {
        int line = 1;
        for (int i = 0; i < offset && i < sql.length(); i++) {
            if (sql.charAt(i) == '\n') {
                line++;
            }
        }
        return line;
    }

    /**
     * The tokens split at the statement delimiter ({@link Kind#END}), without empty statements. In a stored routine,
     * trigger or event written without DELIMITER, a {@code ;} inside its BEGIN … END (or CASE … END) blocks does not
     * end the statement, as Flyway's MySQL parser reads it; IF, LOOP, WHILE and REPEAT close with END IF … and open
     * no block of their own.
     */
    static List<List<Token>> statements(List<Token> tokens) {
        List<List<Token>> statements = new ArrayList<>();
        List<Token> current = new ArrayList<>();
        int blocks = 0;
        for (int i = 0; i < tokens.size(); i++) {
            Token t = tokens.get(i);
            if (t.kind() == Kind.END) {
                if (blocks > 0 && t.text().equals(";")) {
                    current.add(new Token(Kind.SYMBOL, ";", t.offset()));
                    continue;
                }
                if (!current.isEmpty()) {
                    statements.add(current);
                }
                current = new ArrayList<>();
                blocks = 0;
                continue;
            }
            current.add(t);
            if (t.kind() != Kind.WORD || !isRoutine(current)) {
                continue;
            }
            if (t.isWord("BEGIN") || t.isWord("CASE")) {
                blocks++;
            } else if (t.isWord("END")) {
                Token next = i + 1 < tokens.size() ? tokens.get(i + 1) : null;
                boolean closesUnnumbered = next != null && (next.isWord("IF") || next.isWord("LOOP")
                        || next.isWord("WHILE") || next.isWord("REPEAT"));
                if (!closesUnnumbered && blocks > 0) {
                    blocks--;
                }
                if (next != null && next.isWord("CASE")) {
                    current.add(next); // END CASE: the CASE closes, it does not open a block
                    i++;
                }
            }
        }
        if (!current.isEmpty()) {
            statements.add(current);
        }
        return statements;
    }

    private static final Set<String> ROUTINES = Set.of("PROCEDURE", "FUNCTION", "TRIGGER", "EVENT");
    private static final Set<String> NOT_ROUTINES = Set.of("TABLE", "VIEW", "INDEX", "UNIQUE", "FULLTEXT", "SPATIAL",
            "DATABASE", "SCHEMA", "USER", "ROLE", "TEMPORARY", "TABLESPACE", "SERVER", "LOGFILE", "RESOURCE");

    /**
     * {@code CREATE [OR REPLACE] [DEFINER = …] [AGGREGATE] PROCEDURE|FUNCTION|TRIGGER|EVENT …}: a statement whose
     * body runs later (when called, fired or scheduled), not when the migration runs.
     */
    static boolean isRoutine(List<Token> st) {
        if (st.isEmpty() || !st.get(0).isWord("CREATE")) {
            return false;
        }
        for (int i = 1; i < st.size() && i < 16; i++) {
            Token t = st.get(i);
            if (t.isSymbol('(')) {
                return false;
            }
            if (t.kind() == Kind.WORD) {
                String word = t.text().toUpperCase(Locale.ROOT);
                if (ROUTINES.contains(word)) {
                    return true;
                }
                if (NOT_ROUTINES.contains(word)) {
                    return false;
                }
            }
        }
        return false;
    }

    // ---------------------------------------------------------------- tokenizer

    /**
     * Splits a script into tokens, comments and spaces dropped, adjacent strings joined (class comment). Statement
     * ends are {@link Kind#END} tokens: {@code ;}, or the delimiter a {@code DELIMITER} line (mysql client and
     * Flyway syntax, at the start of a statement) sets; with another delimiter, {@code ;} is a plain symbol. Strings,
     * names, hex literals and comments left open at the end of the input are marked {@link Token#open()}.
     */
    static List<Token> tokens(String sql) {
        return tokens(sql, null);
    }

    /** An executable comment {@code /*! … *}{@code /}: its offset and its body (after "!", version digits included). */
    record Executable(int offset, String body) {
    }

    /** As {@link #tokens(String)}; the executable comments skipped go to {@code executables} when it is not null. */
    private static List<Token> tokens(String sql, List<Executable> executables) {
        List<Token> out = new ArrayList<>();
        String delimiter = ";";
        int n = sql.length();
        int i = 0;
        while (i < n) {
            char c = sql.charAt(i);
            if (Character.isWhitespace(c)) {
                i++;
            } else if (!delimiter.equals(";") && sql.startsWith(delimiter, i)) {
                out.add(new Token(Kind.END, delimiter, i));
                i += delimiter.length();
            } else if (c == '#' || isDashComment(sql, i)) {
                i = lineEnd(sql, i);
            } else if (c == '/' && i + 1 < n && sql.charAt(i + 1) == '*') {
                int end = sql.indexOf("*/", i + 2);
                if (end < 0) {
                    out.add(new Token(Kind.OPEN_COMMENT, "/*", i, true));
                }
                if (executables != null && i + 2 < n && sql.charAt(i + 2) == '!') {
                    executables.add(new Executable(i, sql.substring(i + 3, end < 0 ? n : end)));
                }
                i = end < 0 ? n : end + 2;
            } else if (c == '\'' || c == '"') {
                int start = i;
                StringBuilder text = new StringBuilder();
                Scan scan = readString(sql, i, text);
                i = scan.end();
                Token last = out.isEmpty() ? null : out.get(out.size() - 1);
                if (last != null && last.kind() == Kind.STRING) {
                    out.set(out.size() - 1, new Token(Kind.STRING, last.text() + text, last.offset(),
                            last.open() || !scan.closed()));
                } else {
                    out.add(new Token(Kind.STRING, text.toString(), start, !scan.closed()));
                }
            } else if (c == '`') {
                int start = i;
                StringBuilder name = new StringBuilder();
                Scan scan = readQuoted(sql, i, '`', name);
                i = scan.end();
                out.add(new Token(Kind.NAME, name.toString(), start, !scan.closed()));
            } else if (isWordChar(c)) {
                int start = i;
                while (i < n && isWordChar(sql.charAt(i)) && (delimiter.equals(";") || !sql.startsWith(delimiter, i))) {
                    i++;
                }
                String word = sql.substring(start, i);
                boolean statementStart = out.isEmpty() || out.get(out.size() - 1).kind() == Kind.END;
                if (statementStart && word.equalsIgnoreCase("DELIMITER")) {
                    String next = nextDelimiter(sql, i);
                    if (!next.isEmpty()) {
                        delimiter = next;
                        i = lineEnd(sql, i);
                        continue;
                    }
                }
                boolean quoteFollows = i < n && (sql.charAt(i) == '\'' || sql.charAt(i) == '"');
                if (quoteFollows && (word.equalsIgnoreCase("N") || word.startsWith("_"))) {
                    continue; // introducer: the string that follows is the value
                }
                if (quoteFollows && sql.charAt(i) == '\'' && (word.equalsIgnoreCase("X") || word.equalsIgnoreCase("B"))) {
                    StringBuilder digits = new StringBuilder();
                    Scan scan = readQuoted(sql, i, '\'', digits);
                    i = scan.end();
                    String raw = sql.substring(start, i);
                    Token value = word.equalsIgnoreCase("X") ? hex(digits.toString(), raw, start)
                            : new Token(Kind.WORD, raw, start); // a bit literal is not text
                    out.add(scan.closed() ? value : new Token(value.kind(), value.text(), start, true));
                    continue;
                }
                out.add(HEX_NUMBER.matcher(word).matches() ? hex(word.substring(2), word, start)
                        : new Token(Kind.WORD, word, start));
            } else if (c == ';' && delimiter.equals(";")) {
                out.add(new Token(Kind.END, ";", i));
                i++;
            } else {
                out.add(new Token(Kind.SYMBOL, String.valueOf(c), i));
                i++;
            }
        }
        return out;
    }

    /** The delimiter a {@code DELIMITER} line sets: the first run of non-space characters after it on its line. */
    private static String nextDelimiter(String sql, int i) {
        int n = sql.length();
        while (i < n && (sql.charAt(i) == ' ' || sql.charAt(i) == '\t')) {
            i++;
        }
        int start = i;
        while (i < n && !Character.isWhitespace(sql.charAt(i))) {
            i++;
        }
        return sql.substring(start, i);
    }

    /** {@code 0x} and hex digits, the whole word ({@code 0x41g} is an identifier, {@code 0X41} not a hex literal). */
    private static final Pattern HEX_NUMBER = Pattern.compile("0x[0-9a-fA-F]+");

    /** A {@link Kind#HEX} token when {@code digits} are whole bytes of valid UTF-8, else a WORD holding {@code raw}. */
    private static Token hex(String digits, String raw, int offset) {
        String text = utf8(digits);
        return text == null ? new Token(Kind.WORD, raw, offset) : new Token(Kind.HEX, text, offset);
    }

    /** Where a quoted token ends, and whether its closing quote was found. */
    private record Scan(int end, boolean closed) {
    }

    /** The UTF-8 text of hex digits, or null when they are odd in number, not hex or not valid UTF-8. */
    static String utf8(String digits) {
        if (digits.length() % 2 != 0) {
            return null;
        }
        byte[] bytes = new byte[digits.length() / 2];
        for (int k = 0; k < bytes.length; k++) {
            int high = Character.digit(digits.charAt(2 * k), 16);
            int low = Character.digit(digits.charAt(2 * k + 1), 16);
            if (high < 0 || low < 0) {
                return null;
            }
            bytes[k] = (byte) (high * 16 + low);
        }
        try {
            return StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes)).toString();
        } catch (CharacterCodingException e) {
            return null;
        }
    }

    /** {@code --} followed by a space, a control character or the end of the input (MySQL's rule). */
    private static boolean isDashComment(String sql, int i) {
        if (sql.charAt(i) != '-' || i + 1 >= sql.length() || sql.charAt(i + 1) != '-') {
            return false;
        }
        if (i + 2 >= sql.length()) {
            return true;
        }
        char next = sql.charAt(i + 2);
        return next <= ' ' || next == 0x7F;
    }

    private static int lineEnd(String sql, int i) {
        int end = sql.indexOf('\n', i);
        return end < 0 ? sql.length() : end;
    }

    private static boolean isWordChar(char c) {
        return c >= 0x80 || Character.isLetterOrDigit(c) || c == '_' || c == '$';
    }

    /** Reads a quoted string at {@code i} with MySQL's escapes into {@code out}. */
    private static Scan readString(String sql, int i, StringBuilder out) {
        char quote = sql.charAt(i);
        int n = sql.length();
        i++;
        while (i < n) {
            char c = sql.charAt(i);
            if (c == quote) {
                if (i + 1 < n && sql.charAt(i + 1) == quote) {
                    out.append(quote);
                    i += 2;
                    continue;
                }
                return new Scan(i + 1, true);
            }
            if (c == '\\') {
                if (i + 1 >= n) {
                    out.append('\\'); // a backslash at the very end of an unterminated string is kept
                    return new Scan(n, false);
                }
                char e = sql.charAt(i + 1);
                switch (e) {
                    case '0' -> out.append('\0');
                    case 'b' -> out.append('\b');
                    case 'n' -> out.append('\n');
                    case 'r' -> out.append('\r');
                    case 't' -> out.append('\t');
                    case 'Z' -> out.append('\u001A');
                    case '%', '_' -> out.append('\\').append(e);
                    default -> out.append(e);
                }
                i += 2;
                continue;
            }
            out.append(c);
            i++;
        }
        return new Scan(n, false);
    }

    /** Reads a string or name quoted by {@code quote} where only a doubled quote escapes. */
    private static Scan readQuoted(String sql, int i, char quote, StringBuilder out) {
        int n = sql.length();
        i++;
        while (i < n) {
            char c = sql.charAt(i);
            if (c == quote) {
                if (i + 1 < n && sql.charAt(i + 1) == quote) {
                    out.append(quote);
                    i += 2;
                    continue;
                }
                return new Scan(i + 1, true);
            }
            out.append(c);
            i++;
        }
        return new Scan(n, false);
    }
}
