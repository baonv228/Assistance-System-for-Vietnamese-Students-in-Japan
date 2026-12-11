package com.sep490.vsa.feature.moderation.collisions;

import com.sep490.vsa.feature.moderation.collisions.SqlStrings.Op;
import com.sep490.vsa.feature.moderation.collisions.SqlStrings.RowChange;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.params.provider.Arguments.arguments;

class SqlStringsTest {

    private static final String TABLE = "banned_keywords";

    // ---------------------------------------------------------------- literals

    static Stream<Arguments> trickyLiterals() {
        return Stream.of(
                // quotes escaped both ways, in both kinds of strings
                arguments("SELECT 'it''s'", List.of("it's")),
                arguments("SELECT 'it\\'s'", List.of("it's")),
                arguments("SELECT \"say \"\"hi\"\"\"", List.of("say \"hi\"")),
                arguments("SELECT \"a\\\"b\", \"it's\", 'say \"x\"'", List.of("a\"b", "it's", "say \"x\"")),
                // comments holding quotes
                arguments("SELECT 'a' -- it's 'not' here\n, 'b'", List.of("a", "b")),
                arguments("SELECT 'a' # it's 'not' here\n, 'b'", List.of("a", "b")),
                arguments("SELECT 'a' /* it's\n 'not' */, 'b'", List.of("a", "b")),
                arguments("SELECT 'a', /*!40101 'executable comment, skipped' */ 'b'", List.of("a", "b")),
                arguments("SELECT 'a' --", List.of("a")),
                arguments("SELECT 'a' --\t'tab after dashes'\n, 'b'", List.of("a", "b")),
                // "--" without a space after it is two minus signs, not a comment
                arguments("SELECT 1--2, 'z'", List.of("z")),
                // comment markers and punctuation inside strings
                arguments("SELECT 'x -- y', 'p # q', '/* r */', \"-- s\"", List.of("x -- y", "p # q", "/* r */", "-- s")),
                arguments("SELECT 'a;b', '(c)', 'd,e', ')', '('", List.of("a;b", "(c)", "d,e", ")", "(")),
                // Vietnamese and Japanese text
                arguments("INSERT INTO t VALUES ('cờ bạc'), ('パパ活'), ('nhà cái \"uy tín\"')",
                        List.of("cờ bạc", "パパ活", "nhà cái \"uy tín\"")),
                // CRLF line ends: comments end at the line feed, strings keep their own line ends
                arguments("SELECT 'a'\r\n-- note 'x'\r\n, 'b\r\nc'\r\n# 'y'\r\n, 'd'", List.of("a", "b\r\nc", "d")),
                // empty strings
                arguments("SELECT '', \"\", ''''", List.of("", "", "'")),
                // unterminated input never throws: what was read is returned
                arguments("SELECT 'abc", List.of("abc")),
                arguments("SELECT 'ok', 'it''s unfinish", List.of("ok", "it's unfinish")),
                arguments("SELECT 'ok' /* 'never closed", List.of("ok")),
                arguments("SELECT 'end\\", List.of("end\\")),
                // backslash escapes
                arguments("SELECT 'a\\nb', 'c\\td', 'e\\\\f', '\\0', 'g\\Zh', 'i\\rj', 'k\\bl'",
                        List.of("a\nb", "c\td", "e\\f", "\0", "g\u001Ah", "i\rj", "k\bl")),
                arguments("SELECT '50\\%', 'a\\_b', '\\q\\x'", List.of("50\\%", "a\\_b", "qx")),
                // backtick identifiers are names, not literals
                arguments("SELECT `it's`, `a``b'c`, `x#y` FROM `t` WHERE c = 'v'", List.of("v")),
                // adjacent strings are one string
                arguments("SELECT 'a' 'b', 'c'", List.of("ab", "c")),
                arguments("SELECT 'a'\n  /* gap */ \"b\" -- end\n 'c'", List.of("abc")),
                // introducers keep the string, hex and bit literals are not text
                arguments("SELECT _utf8mb4'à', N'b', X'4142', b'01', 'c'", List.of("à", "b", "c")),
                arguments("", List.of()),
                arguments("-- only a comment", List.of()));
    }

    @ParameterizedTest
    @MethodSource("trickyLiterals")
    void readsLiteralsByMySqlRules(String sql, List<String> expected) {
        assertThat(SqlStrings.literals(sql)).containsExactlyElementsOf(expected);
    }

    // ---------------------------------------------------------------- hex literals

    static Stream<Arguments> hexText() {
        return Stream.of(
                // "Y tế", "Nhà ở", "à" as UTF-8 bytes, in source order with the quoted strings
                arguments("SELECT CONVERT(0x592074e1babf USING utf8mb4), 'b', X'4e68c3a020e1bb9f', x'c3a0'",
                        List.of("Y tế", "b", "Nhà ở", "à")),
                // an odd number of digits is not text
                arguments("SELECT 0x592, X'ABC', 'ok'", List.of("ok")),
                // invalid UTF-8: a lone lead byte, 0xFF, a cut three-byte sequence
                arguments("SELECT 0xc3, 0xff41, X'e1ba', 'ok'", List.of("ok")),
                // hex digits inside quoted strings or comments stay as written
                arguments("SELECT '0x592074e1babf', \"X'41'\" -- 0x42\n, 'ok' /* X'43' */",
                        List.of("0x592074e1babf", "X'41'", "ok")),
                // not hex literals: "0X" (MySQL's 0x is case-sensitive), an identifier, a bare 0x, a bit literal
                arguments("SELECT 0X41, 0x41g, 0x, b'0100', X'', 'ok'", List.of("", "ok")),
                // an introducer before a hex literal; a hex literal is never joined to a string
                arguments("SELECT _utf8mb4 0x41, 'a' 0x42", List.of("A", "a", "B")));
    }

    @ParameterizedTest
    @MethodSource("hexText")
    void decodesHexLiteralsHoldingUtf8Text(String sql, List<String> expected) {
        assertThat(SqlStrings.textLiterals(sql)).containsExactlyElementsOf(expected);
    }

    @Test
    void literalsKeepToQuotedStrings() {
        assertThat(SqlStrings.literals("SELECT CONVERT(0x592074e1babf USING utf8mb4), X'42', 'c'"))
                .containsExactly("c");
        assertThat(SqlStrings.utf8("592074e1babf")).isEqualTo("Y tế");
        assertThat(SqlStrings.utf8("")).isEmpty();
        assertThat(SqlStrings.utf8("5")).isNull();
        assertThat(SqlStrings.utf8("zz")).isNull();
    }

    @Test
    void readsKeywordsWrittenAsHexText() {
        String sql = "INSERT INTO banned_keywords (keyword) VALUES (0x592074e1babf), "
                + "(CONVERT(0x4e68c3a0 USING utf8mb4)), (X'c3a0'), (_utf8mb4 0x41), (CONVERT('b' USING utf8mb4));";
        assertThat(SqlStrings.insertedRows(sql, TABLE))
                .containsExactly(List.of("Y tế"), List.of("Nhà"), List.of("à"), List.of("A"), List.of("b"));
        assertThat(SqlStrings.rowChanges(sql, TABLE, "keyword"))
                .containsExactly(new RowChange(Op.INSERT, List.of("Y tế", "Nhà", "à", "A", "b"), 1));
        assertThat(SqlStrings.deletedKeywords("DELETE FROM banned_keywords WHERE keyword IN (0x592074e1babf, 'c')",
                TABLE, "keyword")).containsExactly("Y tế", "c");
        // hex that is not UTF-8 text is not a keyword the tool could analyse: refused, never skipped
        assertThatThrownBy(() -> SqlStrings.rowChanges(
                "INSERT INTO banned_keywords (keyword) VALUES (0xc3)", TABLE, "keyword"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    // ---------------------------------------------------------------- insertedRows

    @Test
    void readsMultiRowInsertsWithCommentsBetweenRows() {
        String sql = """
                -- a header that mentions INSERT INTO banned_keywords VALUES ('not this');
                INSERT IGNORE INTO banned_keywords (keyword) VALUES
                 -- gambling: ('not', 'this') either
                 ('kèo nhà cái'), ('nhà cái uy tín'),
                 /* a block comment, it's fine */ ('soi kèo'),
                 # hash comment
                 ('fb88'), ('パパ活');
                INSERT INTO other_table (keyword) VALUES ('other');
                """;
        assertThat(SqlStrings.insertedRows(sql, TABLE)).containsExactly(
                List.of("kèo nhà cái"), List.of("nhà cái uy tín"), List.of("soi kèo"), List.of("fb88"),
                List.of("パパ活"));
    }

    @Test
    void readsEveryFormOfInsertIntoTheTableOnly() {
        String sql = "insert into banned_keywords values ('lower');\r\n"
                + "INSERT INTO `banned_keywords` (`keyword`) VALUES ('backticks');\n"
                + "INSERT INTO asvsj.banned_keywords (keyword) VALUE ('schema');\n"
                + "INSERT INTO banned_keywords_archive (keyword) VALUES ('archive');\n"
                + "INSERT INTO archive_banned_keywords (keyword) VALUES ('archive2');\n"
                + "REPLACE INTO banned_keywords (keyword) VALUES ('replace');\n"
                + "INSERT LOW_PRIORITY IGNORE INTO BANNED_KEYWORDS (keyword, created_by) VALUES ('two', NULL), "
                + "('cols', 7) ON DUPLICATE KEY UPDATE keyword = 'not a row';\n"
                + "INSERT INTO banned_keywords (keyword) VALUES ROW('row1'), ROW('row2');\n"
                + "INSERT INTO banned_keywords SET keyword = 'set form', created_by = NULL;\n"
                + "INSERT INTO banned_keywords (id, keyword, created_by, created_at) VALUES (1, LOWER('NESTED'), "
                + "NULL, NOW())";
        assertThat(SqlStrings.insertedRows(sql, TABLE)).containsExactly(
                List.of("lower"), List.of("backticks"), List.of("schema"), List.of("replace"), List.of("two"),
                List.of("cols"), List.of("row1"), List.of("row2"), List.of("set form"), List.of("NESTED"));
    }

    @Test
    void returnsEveryLiteralOfARowInOrder() {
        String sql = "INSERT INTO banned_keywords (keyword, note) VALUES ('a', 'n1'), ('b', NULL), ('c;d', 'e)f');";
        assertThat(SqlStrings.insertedRows(sql, TABLE))
                .containsExactly(List.of("a", "n1"), List.of("b"), List.of("c;d", "e)f"));
    }

    @Test
    void ignoresInsertsWrittenInsideStringsAndComments() {
        String sql = "SELECT 'INSERT INTO banned_keywords VALUES (''x'')';\n"
                + "-- INSERT INTO banned_keywords VALUES ('y');\n"
                + "/* INSERT INTO banned_keywords VALUES ('z'); */\n"
                + "INSERT INTO places (name_vi) VALUES ('INSERT INTO banned_keywords');";
        assertThat(SqlStrings.insertedRows(sql, TABLE)).isEmpty();
    }

    @Test
    void refusesAScriptEndingInsideAStringOrComment() {
        // the keyword readers refuse what the text readers return leniently (see the literal table above)
        assertThatThrownBy(() -> SqlStrings.insertedRows("INSERT INTO banned_keywords VALUES ('a'), ('b", TABLE))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("line 1")
                .hasMessageContaining("string that is never closed");
        assertThatThrownBy(() -> SqlStrings.rowChanges(
                "INSERT INTO banned_keywords (keyword)\nVALUES ('a'),\n ('it''s);\nSELECT 1;", TABLE, "keyword"))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("line 3");
        for (String sql : List.of(
                "INSERT INTO banned_keywords (keyword) VALUES ('a'); /* never closed",
                "INSERT INTO `banned_keywords (keyword) VALUES ('a');",
                "INSERT INTO banned_keywords (keyword) VALUES (X'41);",
                "DELETE FROM banned_keywords WHERE keyword = 'a")) {
            assertThatThrownBy(() -> SqlStrings.rowChanges(sql, TABLE, "keyword"))
                    .as(sql).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> SqlStrings.deletedKeywords(sql, TABLE, "keyword"))
                    .as(sql).isInstanceOf(IllegalArgumentException.class);
        }
        assertThat(SqlStrings.literals("INSERT INTO banned_keywords VALUES ('a'), ('b")).containsExactly("a", "b");
    }

    // ---------------------------------------------------------------- routines, DELIMITER, dynamic SQL

    @Test
    void refusesARoutineThatNamesTheTable() {
        for (String sql : List.of(
                // the review's case: DELIMITER, body, CALL
                "DELIMITER //\nCREATE PROCEDURE add_kw() BEGIN\n  INSERT INTO banned_keywords (keyword) "
                        + "VALUES ('kèo mới');\nEND //\nDELIMITER ;\nCALL add_kw();\n",
                // without DELIMITER, the insert as the second statement of the body
                "SELECT 1;\nCREATE PROCEDURE p() BEGIN SELECT 1; INSERT INTO banned_keywords (keyword) VALUES ('x'); "
                        + "END;",
                "CREATE DEFINER=`root`@`localhost` FUNCTION f() RETURNS INT DETERMINISTIC RETURN "
                        + "(SELECT COUNT(*) FROM banned_keywords);",
                "CREATE TRIGGER lower_kw BEFORE INSERT ON banned_keywords FOR EACH ROW SET NEW.keyword = LOWER(NEW.keyword);",
                "CREATE EVENT purge ON SCHEDULE EVERY 1 DAY DO DELETE FROM banned_keywords WHERE keyword = 'x';",
                "CREATE PROCEDURE p() BEGIN SET @s = 'DELETE FROM banned_keywords'; END;")) {
            assertThatThrownBy(() -> SqlStrings.rowChanges(sql, TABLE, "keyword"))
                    .as(sql).isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("procedure, function, trigger or event");
        }
        assertThatThrownBy(() -> SqlStrings.insertedRows("-- one\n-- two\nDELIMITER $$\nCREATE PROCEDURE p()\nBEGIN\n"
                + "INSERT INTO banned_keywords (keyword) VALUES ('x');\nEND$$", TABLE))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("line 4");
    }

    @Test
    void readsPastRoutinesThatLeaveTheTableAlone() {
        String sql = """
                CREATE TRIGGER trg BEFORE INSERT ON places FOR EACH ROW BEGIN
                  IF NEW.name_vi IS NULL THEN
                    SET NEW.name_vi = CASE WHEN NEW.name_en IS NULL THEN 'Không tên' ELSE NEW.name_en END;
                  END IF;
                  CASE NEW.status WHEN 'X' THEN SET NEW.status = 'ACTIVE'; ELSE BEGIN END; END CASE;
                END;
                INSERT INTO banned_keywords (keyword) VALUES ('sau trigger');
                DELIMITER $$
                CREATE PROCEDURE p() BEGIN SELECT 1; END$$
                DELIMITER ;
                INSERT INTO banned_keywords (keyword) VALUES ('sau thủ tục');
                CALL p();
                """;
        assertThat(SqlStrings.rowChanges(sql, TABLE, "keyword")).containsExactly(
                new RowChange(Op.INSERT, List.of("sau trigger"), 7),
                new RowChange(Op.INSERT, List.of("sau thủ tục"), 11));
        assertThat(SqlStrings.literals("DELIMITER //\nSELECT 'a', delimiter FROM t //\nDELIMITER ;\nSELECT 'b';"))
                .containsExactly("a", "b");
    }

    @Test
    void splitsStatementsLikeFlyway() {
        List<List<SqlStrings.Token>> statements = SqlStrings.statements(SqlStrings.tokens(
                "CREATE TABLE event (id INT); CREATE PROCEDURE p() BEGIN SELECT 1; SELECT 2; END; SELECT 3;"));
        assertThat(statements).hasSize(3);
        assertThat(SqlStrings.isRoutine(statements.get(0))).isFalse();
        assertThat(SqlStrings.isRoutine(statements.get(1))).isTrue();
        assertThat(SqlStrings.isRoutine(SqlStrings.tokens("CREATE OR REPLACE DEFINER = 'a'@'b' AGGREGATE FUNCTION f"))).isTrue();
        assertThat(SqlStrings.isRoutine(SqlStrings.tokens("CREATE ALGORITHM = MERGE VIEW v AS SELECT 1"))).isFalse();
    }

    @Test
    void refusesDynamicSqlAndCallsNamingTheTable() {
        assertThatThrownBy(() -> SqlStrings.rowChanges("SELECT 1;\nSET @s = 'INSERT INTO banned_keywords (keyword) "
                + "VALUES (''x'')';\nPREPARE stmt FROM @s;\nEXECUTE stmt;\nDEALLOCATE PREPARE stmt;", TABLE, "keyword"))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("line 2")
                .hasMessageContaining("PREPARE");
        assertThatThrownBy(() -> SqlStrings.insertedRows("PREPARE s FROM 'DELETE FROM BANNED_KEYWORDS';", TABLE))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> SqlStrings.rowChanges("CALL add_keyword('banned_keywords', 'x');", TABLE, "keyword"))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("CALL");
        // dynamic SQL on other tables, CALLs that do not name it, and strings naming it without any PREPARE are fine
        assertThat(SqlStrings.rowChanges("SET @s = 'SELECT * FROM banned_keywords_archive'; PREPARE s FROM @s; "
                + "EXECUTE s; CALL refresh();", TABLE, "keyword")).isEmpty();
        assertThat(SqlStrings.rowChanges("INSERT INTO notes (text) VALUES ('INSERT INTO banned_keywords'); "
                + "CALL refresh();", TABLE, "keyword")).isEmpty();
    }

    @Test
    void acceptsDdlOnTheTable() {
        String sql = """
                CREATE TABLE IF NOT EXISTS banned_keywords (
                  id BIGINT AUTO_INCREMENT PRIMARY KEY,
                  keyword VARCHAR(100) NOT NULL UNIQUE -- 'a comment'
                ) ENGINE=InnoDB;
                ALTER TABLE banned_keywords
                  MODIFY keyword VARCHAR(100) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_as_ci NOT NULL;
                CREATE INDEX ix_kw ON banned_keywords (keyword);
                """;
        assertThat(SqlStrings.rowChanges(sql, TABLE, "keyword")).isEmpty();
        assertThatThrownBy(() -> SqlStrings.rowChanges(
                "CREATE TABLE banned_keywords AS SELECT 'x' AS keyword;", TABLE, "keyword"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void refusesInsertFormsWhoseRowsItCannotRead() {
        assertThatThrownBy(() -> SqlStrings.insertedRows(
                "SELECT 1;\nINSERT INTO banned_keywords (keyword) SELECT 'x' FROM dual;", TABLE))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("line 2");
        assertThatThrownBy(() -> SqlStrings.insertedRows("INSERT INTO banned_keywords (SELECT 'x')", TABLE))
                .isInstanceOf(IllegalArgumentException.class);
        // the same forms on another table are none of its business
        assertThat(SqlStrings.insertedRows("INSERT INTO other (k) SELECT 'x' FROM dual", TABLE)).isEmpty();
    }

    // ---------------------------------------------------------------- deletes

    @Test
    void readsDeletedKeywords() {
        String sql = "DELETE FROM banned_keywords WHERE keyword = 'a';\n"
                + "delete from `banned_keywords` where keyword in ('b', 'c');\n"
                + "DELETE FROM banned_keywords WHERE (keyword = 'd' OR 'e' = keyword) OR keyword IN ('f');\n"
                + "DELETE FROM banned_keywords bk WHERE bk.keyword = 'g';\n"
                + "DELETE IGNORE FROM asvsj.banned_keywords AS k WHERE k.`keyword` IN (\n  'h', -- note\n  'i');\n"
                + "DELETE FROM banned_keywords_archive WHERE keyword = 'not this';\n"
                + "DELETE FROM other WHERE keyword IN (SELECT keyword FROM banned_keywords);";
        assertThat(SqlStrings.deletedKeywords(sql, TABLE, "keyword"))
                .containsExactly("a", "b", "c", "d", "e", "f", "g", "h", "i");
    }

    @Test
    void refusesDeletesWhoseRowsItCannotName() {
        for (String sql : List.of(
                "DELETE FROM banned_keywords WHERE keyword LIKE 'x%'",
                "DELETE FROM banned_keywords WHERE id = 3",
                "DELETE FROM banned_keywords WHERE keyword = 'a' AND created_by = 1",
                "DELETE FROM banned_keywords WHERE keyword NOT IN ('a')",
                "DELETE FROM banned_keywords WHERE keyword = 'a' LIMIT 1",
                "DELETE FROM banned_keywords",
                "DELETE bk FROM banned_keywords bk JOIN users u ON u.id = bk.created_by",
                "DELETE FROM a USING a JOIN banned_keywords b ON a.x = b.id")) {
            assertThatThrownBy(() -> SqlStrings.deletedKeywords(sql, TABLE, "keyword"))
                    .as(sql).isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void listsInsertsAndDeletesInStatementOrder() {
        String sql = "INSERT INTO banned_keywords (created_by, keyword) VALUES (NULL, 'a'), (1, 'b');\n"
                + "DELETE FROM banned_keywords WHERE keyword = 'a';\n"
                + "TRUNCATE TABLE banned_keywords;\n"
                + "INSERT INTO banned_keywords (note, keyword) VALUES ('first literal', 'c');\n"
                + "ALTER TABLE banned_keywords MODIFY keyword VARCHAR(100) COLLATE utf8mb4_0900_as_ci NOT NULL;\n"
                + "DROP TABLE IF EXISTS banned_keywords;\n"
                + "INSERT INTO banned_keywords VALUES (NULL, 'd', NULL, NOW());\n"
                + "DELETE FROM banned_keywords;";
        assertThat(SqlStrings.rowChanges(sql, TABLE, "keyword")).containsExactly(
                new RowChange(Op.INSERT, List.of("a", "b"), 1),
                new RowChange(Op.DELETE, List.of("a"), 2),
                new RowChange(Op.DELETE_ALL, List.of(), 3),
                new RowChange(Op.INSERT, List.of("c"), 4),
                new RowChange(Op.DELETE_ALL, List.of(), 6),
                new RowChange(Op.INSERT, List.of("d"), 7),
                new RowChange(Op.DELETE_ALL, List.of(), 8));
    }

    @Test
    void refusesOtherWritesToTheTable() {
        for (String sql : List.of(
                // UPDATE that sets the keyword column, in every spelling of the target
                "UPDATE banned_keywords SET keyword = 'x' WHERE keyword = 'y'",
                "UPDATE banned_keywords k JOIN users u ON u.id = k.created_by SET k.keyword = 'x'",
                "UPDATE banned_keywords SET created_by = NULL, `KEYWORD` = 'x'",
                "UPDATE LOW_PRIORITY IGNORE asvsj.banned_keywords AS b SET b.Keyword = UPPER(b.keyword) "
                        + "ORDER BY id LIMIT 3",
                "UPDATE banned_keywords SET asvsj.banned_keywords.keyword = 'x'",
                "UPDATE banned_keywords SET (keyword) = ('x')",
                "UPDATE banned_keywords SET",
                "WITH x AS (SELECT 1) UPDATE banned_keywords SET keyword = 'x'",
                // DELETE forms whose rows cannot be named, also behind WITH
                "WITH old AS (SELECT keyword FROM banned_keywords) DELETE FROM banned_keywords "
                        + "WHERE keyword IN (SELECT keyword FROM old)",
                "DELETE FROM banned_keywords WHERE keyword LIKE 'x%'",
                // inserts that may change or delete another keyword's row, or whose rows cannot be read
                "INSERT INTO banned_keywords (keyword) VALUES ('a') ON DUPLICATE KEY UPDATE keyword = 'b'",
                "INSERT INTO banned_keywords SET keyword = 'a' ON DUPLICATE KEY UPDATE created_by = 1, t.keyword = 'b'",
                "REPLACE INTO banned_keywords (id, keyword) VALUES (5, 'x')",
                "REPLACE INTO banned_keywords VALUES (5, 'x', NULL, NOW())",
                "INSERT INTO banned_keywords (keyword) SELECT name FROM tags",
                "INSERT INTO banned_keywords (created_by) VALUES (1)",
                "INSERT INTO banned_keywords (keyword) VALUES (CONCAT('a', 'b'))",
                "INSERT INTO banned_keywords VALUES (1, NULL)",
                // the table renamed away, another table renamed into it, a column renamed
                "RENAME TABLE banned_keywords TO old_keywords",
                "RENAME TABLE kw_new TO banned_keywords",
                "ALTER TABLE banned_keywords RENAME TO old_keywords",
                "ALTER TABLE kw_new RENAME TO banned_keywords",
                "ALTER TABLE kw_new RENAME banned_keywords",
                "ALTER TABLE `kw_new` ADD COLUMN note TEXT, RENAME AS `asvsj`.`banned_keywords`",
                "ALTER TABLE banned_keywords RENAME COLUMN keyword TO kw",
                // filled from elsewhere, hidden by a temporary table, emptied by another table's deletes
                "CREATE TABLE banned_keywords AS SELECT name AS keyword FROM tags",
                "CREATE TABLE IF NOT EXISTS banned_keywords (keyword VARCHAR(100)) TABLE kw_new",
                "LOAD DATA INFILE 'k.csv' INTO TABLE banned_keywords",
                "CREATE TEMPORARY TABLE banned_keywords (keyword VARCHAR(100))",
                "CREATE TEMPORARY TABLE IF NOT EXISTS asvsj.banned_keywords LIKE kw_template",
                "CREATE TABLE banned_keywords (id BIGINT PRIMARY KEY, keyword VARCHAR(100), created_by BIGINT, "
                        + "FOREIGN KEY (created_by) REFERENCES users (id) ON DELETE CASCADE)",
                "ALTER TABLE banned_keywords ADD CONSTRAINT fk_kw_creator FOREIGN KEY (created_by) REFERENCES users (id) "
                        + "ON UPDATE CASCADE ON DELETE CASCADE",
                // written through a view
                "CREATE VIEW kw AS SELECT id, keyword FROM banned_keywords",
                "CREATE OR REPLACE ALGORITHM = MERGE DEFINER = `root`@`%` SQL SECURITY INVOKER VIEW kw (k) AS "
                        + "SELECT keyword FROM asvsj.banned_keywords WHERE id > 0",
                "ALTER VIEW kw AS SELECT keyword FROM `banned_keywords`",
                // executable comments, which MySQL runs
                "/*!80000 INSERT INTO banned_keywords (keyword) VALUES ('vay nặng lãi') */",
                "INSERT INTO banned_keywords (keyword) VALUES ('a');\n/*! DELETE FROM `banned_keywords` */;",
                "/*!40000 ALTER TABLE banned_keywords DISABLE KEYS */",
                // ANSI_QUOTES: double quotes would then be names, here and in later migrations
                "SET sql_mode = 'ANSI_QUOTES'; INSERT INTO \"banned_keywords\" (keyword) VALUES ('x')",
                "SET SESSION sql_mode = CONCAT(@@sql_mode, ',ANSI_QUOTES')",
                "SET @@SESSION.sql_mode = 'ansi'",
                "/*!40101 SET SQL_MODE='ANSI' */;",
                // Flyway placeholders change the statement before MySQL reads it
                "INSERT INTO ${flyway:defaultSchema}.banned_keywords (keyword) VALUES ('x')",
                "INSERT INTO banned_keywords (keyword) VALUES ('${prefix} x')",
                // a trigger on it
                "CREATE TRIGGER kw BEFORE UPDATE ON banned_keywords FOR EACH ROW SET NEW.created_by = NULL")) {
            assertThatThrownBy(() -> SqlStrings.rowChanges(sql, TABLE, "keyword"))
                    .as(sql).isInstanceOf(IllegalArgumentException.class).hasMessageStartingWith("Cannot read the rows");
        }
        // writes to other tables and reads of this one are fine
        assertThat(SqlStrings.rowChanges("UPDATE users SET name = 'banned_keywords'; "
                + "SELECT keyword FROM banned_keywords; UPDATE users u SET u.x = (SELECT 1 FROM banned_keywords)",
                TABLE, "keyword")).isEmpty();
    }

    @Test
    void readsWritesThatLeaveTheKeywordColumnAlone() {
        String sql = """
                INSERT INTO banned_keywords (keyword) VALUES ('a'), ('b');
                UPDATE banned_keywords SET created_by = NULL WHERE created_by = 5;
                UPDATE `banned_keywords` SET `created_at` = NOW(), created_by = (SELECT id FROM users WHERE email = 'keyword');
                UPDATE asvsj.banned_keywords bk JOIN users u ON u.id = bk.created_by SET bk.created_by = NULL WHERE u.status = 'DELETED';
                WITH gone AS (SELECT id FROM users WHERE status = 'DELETED') UPDATE banned_keywords SET created_by = NULL WHERE created_by IN (SELECT id FROM gone);
                WITH RECURSIVE k (n) AS (SELECT 1 UNION ALL SELECT n + 1 FROM k WHERE n < 3) SELECT keyword FROM banned_keywords, k;
                WITH x AS (SELECT 'b' AS k) DELETE FROM banned_keywords WHERE keyword = 'b';
                INSERT INTO banned_keywords (keyword, created_by) VALUES ('c', 1) ON DUPLICATE KEY UPDATE created_by = VALUES(created_by);
                REPLACE INTO banned_keywords (keyword) VALUES ('d');
                CREATE TRIGGER other BEFORE UPDATE ON places FOR EACH ROW SET NEW.updated_at = NOW();
                """;
        assertThat(SqlStrings.rowChanges(sql, TABLE, "keyword")).containsExactly(
                new RowChange(Op.INSERT, List.of("a", "b"), 1),
                new RowChange(Op.DELETE, List.of("b"), 7),
                new RowChange(Op.INSERT, List.of("c"), 8),
                new RowChange(Op.INSERT, List.of("d"), 9));
    }

    @Test
    void readsPastWhatOnlyLooksLikeTheseWrites() {
        String sql = """
                /*!40101 SET @OLD_SQL_MODE=@@SQL_MODE, SQL_MODE='NO_AUTO_VALUE_ON_ZERO' */;
                /*!40014 SET @OLD_UNIQUE_CHECKS=@@UNIQUE_CHECKS, UNIQUE_CHECKS=0 */;
                SET sql_mode = 'STRICT_TRANS_TABLES,NO_ZERO_DATE';
                INSERT INTO banned_keywords (keyword) VALUES ('a');
                ALTER TABLE kw_old RENAME TO kw_archive;
                CREATE VIEW active_users AS SELECT * FROM users;
                CREATE TEMPORARY TABLE tmp_kw LIKE banned_keywords;
                CREATE TABLE kw_flags (kw_id BIGINT, FOREIGN KEY (kw_id) REFERENCES banned_keywords (id) ON DELETE CASCADE);
                ALTER TABLE banned_keywords ADD CONSTRAINT fk_kw_creator FOREIGN KEY (created_by) REFERENCES users (id) ON DELETE SET NULL;
                SELECT /*+ MAX_EXECUTION_TIME(1000) */ keyword FROM banned_keywords;
                INSERT INTO places (name_vi) VALUES ('${place_name}');
                /* INSERT INTO banned_keywords (keyword) VALUES ('in a comment') */
                INSERT INTO banned_keywords (keyword) VALUES ('b');
                """;
        assertThat(SqlStrings.rowChanges(sql, TABLE, "keyword")).containsExactly(
                new RowChange(Op.INSERT, List.of("a"), 4), new RowChange(Op.INSERT, List.of("b"), 13));
    }
}
