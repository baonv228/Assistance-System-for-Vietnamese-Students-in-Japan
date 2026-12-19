package com.sep490.vsa.feature.moderation.collisions;

import com.sep490.vsa.feature.moderation.collisions.CorpusSources.CorpusText;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The extraction rules are checked on texts and on a repository written here. The real repository is checked only by
 * rules that hold whatever teammates edit, plus the contents of pushed migrations (V1, V5, V6, V19), which never change.
 */
@Timeout(10)
class CorpusSourcesTest {

    private static List<CorpusText> repository;
    private static Map<String, String> byPath;

    @TempDir
    static Path fakeRoot;
    private static List<CorpusText> fakeTexts;
    private static Map<String, String> fake;

    @BeforeAll
    static void readRepository() throws IOException {
        long start = System.nanoTime();
        repository = CorpusSources.repositoryTexts(Path.of(""));
        byPath = repository.stream().collect(Collectors.toMap(CorpusText::path, CorpusText::text));
        long chars = repository.stream().mapToLong(t -> t.text().length()).sum();
        System.out.printf("[CorpusSourcesTest] repository corpus: %d files, %,d characters, read in %d ms%n",
                repository.size(), chars, (System.nanoTime() - start) / 1_000_000);
    }

    /** A repository shaped like the real one, with files standing in for the ones teammates edit. */
    @BeforeAll
    static void readFakeRepository() throws IOException {
        write(fakeRoot, "CLAUDE.md", "# Senpai ơi\r\nGhi chú: \"Senpai ơi\" là tên ứng dụng.\r\n");
        write(fakeRoot, "docs/assistant/assistant-design.md", "## Trợ lý Senpai\nTrả lời từ Cẩm nang.");
        write(fakeRoot, "src/main/resources/db/migration/V6__keywords.sql", """
                -- Left out on purpose: "gạ tình"
                /* 'xổ số' in a block comment */
                INSERT INTO banned_keywords (keyword) VALUES ('cờ bạc'), ('mại dâm');
                """);
        write(fakeRoot, "src/main/resources/db/migration/areas/V10__japan_areas.sql",
                "INSERT INTO areas (name_en) VALUES ('Arakawa-ku');");
        write(fakeRoot, "src/main/resources/db/migration/V19__guides.sql", """
                INSERT INTO catalog_items (name) VALUES (CONVERT(0x592074e1babf USING utf8mb4)),
                  (_utf8mb4 X'4e68c3a020e1bb9f'), ('Sinh hoạt'), (0x123), (0xff), ('0x4e68');
                """);
        write(fakeRoot, "src/main/resources/dev/sample-data.sql", """
                -- "Ga Ueno" only in a comment
                INSERT INTO places (name_vi, address) VALUES ('Ga Nippori', 'O''Hara, Arakawa'), ("Lawson \\"Nippori\\"", NULL);
                """);
        write(fakeRoot, "src/test/resources/assistant/live-kb-snapshot.json", """
                {"fetchedAt": "2026-12-07", "guides": [{"title": "Nh\\u1eadt B\\u1ea3n",
                 "body": "Khai b\\u00e1o h\\u1ea3i quan\\nkhi nh\\u1eadp c\\u1ea3nh"}]}
                """);
        write(fakeRoot, "src/main/resources/static/pages/emergency.html", """
                <!doctype html>
                <html lang="vi"><head>
                  <meta charset="UTF-8">
                  <title>Khẩn cấp – Senpai ơi</title>
                  <meta name="description" content="Số khẩn cấp ở Nhật Bản và câu nhờ giúp đỡ.">
                  <script type="module">navigator.serviceWorker.register("/emergency-sw.js");</script>
                  <style>.lead::before { content: "không phải chữ"; }</style>
                </head>
                <body>
                <!-- the help numbers -->
                <p class="lead">Gọi 110 và 119 <strong>miễn phí</strong>, 24&nbsp;giờ.</p>
                <a class="btn" href="tel:110" aria-label="Gọi cảnh sát 110">110</a>
                </body></html>
                """);
        write(fakeRoot, "src/main/resources/static/assets/js/components/site-header.js", """
                // Header of every page: the help numbers sit before the account buttons
                /* "the help numbers" in a 'block' comment */
                import { esc, ic } from "../lib/ui.js";
                const TABS = [{ key: "map", label: "Bản đồ", href: "/map" }];
                const ONLY_DIGITS = /^[0-9"']+$/; // a regex holding quotes
                export function emergencyButton() {
                  return `<a class="btn em-btn" href="/emergency" title="Khẩn cấp: số gọi cứu hộ, cảnh sát, cấp cứu">${ic("emergency")}<span class="who">Khẩn cấp</span></a>`;
                }
                """);
        fakeTexts = CorpusSources.repositoryTexts(fakeRoot);
        fake = fakeTexts.stream().collect(Collectors.toMap(CorpusText::path, CorpusText::text));
    }

    // ---------------------------------------------------------------- JSON

    @Test
    void jsonGivesStringValuesWithEscapesDecoded() {
        String json = """
                {"title": "Xin chào", "list" : ["\\u1ea1\\u0111", "line\\nnext\\ttab", "q\\"x\\\\y\\/z"],
                 "nested": {"emoji": "\\ud83d\\ude00 😀", "n": 12, "ok": true, "none": null},
                 "empty": "", "key with \\" quote": "value: with colon", "bad": "\\q\\u12"}
                """;
        assertThat(CorpusSources.jsonStrings(json)).containsExactly(
                "Xin chào", "ạđ", "line\nnext\ttab", "q\"x\\y/z", "😀 😀", "", "value: with colon", "qu12");
    }

    @Test
    void jsonNeverThrowsOnBrokenInput() {
        assertThat(CorpusSources.jsonStrings("{\"a\": \"cut off")).containsExactly("cut off");
        assertThat(CorpusSources.jsonStrings("{\"a\": \"x\\")).containsExactly("x\\");
        assertThat(CorpusSources.jsonStrings("")).isEmpty();
    }

    // ---------------------------------------------------------------- HTML

    @Test
    void htmlGivesTheVisibleTextOnly() {
        String html = """
                <!doctype html>
                <html lang="vi"><head>
                  <meta charset="UTF-8">
                  <title>Khẩn cấp – Senpai ơi</title>
                  <meta name="description" content="Số khẩn cấp ở Nhật Bản &amp; câu nhờ giúp đỡ.">
                  <style>.a > b { content: "không phải chữ"; }</style>
                  <script type="module">if (a < b && c > d) { show("không hiện"); }</script>
                </head>
                <body>
                <!-- a comment with "Vietnamese" text: Khẩn cấp, <b>not shown</b> -->
                <h1><span class="ic" aria-hidden="true">emergency</span>Khẩn cấp</h1>
                <p class="lead">Gọi 110 và
                    119 <strong>miễn phí</strong>, 24&nbsp;giờ.</p>
                <a href="/x" title="Mở trang &quot;Bản đồ&quot;">Bản đồ</a><a href="/y">Hỏi-Đáp</a>
                <input placeholder='Tìm địa điểm' value="giá trị">
                <img src="a.jpg" alt="Ảnh ga Nippori"><br/>
                <p>a &lt; b &#39;quoted&#39; &#x1F600; &#7841; &unknown; & 3 < 4</p>
                <SCRIPT>document.write("<p>không hiện</p>")</SCRIPT>
                </body></html>
                """;
        assertThat(CorpusSources.htmlText(html).split("\n")).containsExactly(
                "Khẩn cấp – Senpai ơi",
                "Số khẩn cấp ở Nhật Bản & câu nhờ giúp đỡ.",
                "emergency",
                "Khẩn cấp",
                "Gọi 110 và 119 miễn phí , 24 giờ.",
                "Mở trang \"Bản đồ\"",
                "Bản đồ",
                "Hỏi-Đáp",
                "Tìm địa điểm",
                "Ảnh ga Nippori",
                "a < b 'quoted' 😀 ạ &unknown; & 3 < 4");
    }

    @Test
    void htmlCanTreatLineEndsAsBreaks() {
        String fragment = "<a title=\"Mở \n ngay\">Bạn chưa có\nbài viết</a>";
        assertThat(CorpusSources.htmlText(fragment)).isEqualTo("Mở ngay\nBạn chưa có bài viết");
        assertThat(CorpusSources.htmlText(fragment, true)).isEqualTo("Mở\nngay\nBạn chưa có\nbài viết");
    }

    @Test
    void htmlNeverThrowsOnBrokenInput() {
        assertThat(CorpusSources.htmlText("<p title=\"never closed>Chữ")).isEqualTo("never closed>Chữ");
        assertThat(CorpusSources.htmlText("Chữ <!-- open comment")).isEqualTo("Chữ");
        assertThat(CorpusSources.htmlText("<script>x = '<p>'")).isEmpty();
        assertThat(CorpusSources.htmlText("trước <")).isEqualTo("trước <");
    }

    // ---------------------------------------------------------------- JavaScript

    @Test
    void jsGivesStringsAndTemplateText() {
        String js = """
                // don't read "comments"
                /* it's a 'block' comment */
                import { esc } from "../lib/ui.js";
                const ESC = /^[a-z0-9=.,+" -]*$/i, SLASH = /[/'"]/g; // regexes holding quotes
                const half = total / 2 / count, label = 'Đã lưu';
                function f(s) { return /'/.test(s) ? s.replace(/\\/\\*"/g, "") : `Xin ${esc(s)} chào`; }
                const nested = `<b>${n ? `có ${n} "bài"` : 'không'}</b>`;
                const escapes = "\\u1ea1\\u{1F600}\\x41\\n\\tb\\
                c";
                const unterminated = 'mở
                const after = "sau";
                const crlf = `một\r\nhai`;
                """;
        assertThat(CorpusSources.jsStrings(js)).containsExactly(
                "../lib/ui.js",
                "Đã lưu",
                "",
                "Xin \n chào",
                "<b>\n</b>",
                "có \n \"bài\"",
                "không",
                "ạ😀A\n\tbc",
                "mở",
                "sau",
                "một\nhai");
    }

    @Test
    void jsTextReducesMarkupToItsVisibleText() {
        String js = """
                const a = `<a class="btn em-btn" href="/emergency" title="Khẩn cấp: số gọi cứu hộ" ${x}>${ic("emergency")}<span class="who">Khẩn cấp</span></a>`;
                const b = "click", c = `/api/places/${id}`;
                """;
        assertThat(CorpusSources.jsText(js).split("\n")).containsExactly(
                "Khẩn cấp: số gọi cứu hộ", "Khẩn cấp", "emergency", "click", "/api/places/");
    }

    @Test
    void jsNeverThrowsOnBrokenInput() {
        assertThat(CorpusSources.jsStrings("x = `open ${ \"a\" ")).containsExactly("open \n", "a");
        assertThat(CorpusSources.jsStrings("/* open comment 'x'")).isEmpty();
        assertThat(CorpusSources.jsStrings("a = b / c; d = 'e'")).containsExactly("e");
        assertThat(CorpusSources.jsStrings("x = \"\\")).containsExactly("");
    }

    // ---------------------------------------------------------------- a small fake repository

    @Test
    void readsOnlyTheListedSourcesInPathOrder(@TempDir Path repo) throws IOException {
        write(repo, "CLAUDE.md", "# Senpai ơi\r\nGhi chú của nhóm.");
        write(repo, "README.md", "not listed");
        write(repo, "docs/b/notes.md", "Tài liệu");
        write(repo, "docs/a.txt", "not markdown");
        write(repo, "src/main/resources/db/migration/V1__init.sql",
                "INSERT INTO t VALUES ('Kinh nghiệm'), (CONVERT(0x592074e1babf USING utf8mb4)), ('Nhà ở');");
        write(repo, "src/main/resources/db/migration/V10__japan_areas.sql", "INSERT INTO areas VALUES ('Arakawa-ku');");
        write(repo, "src/main/resources/db/migration/V11__empty.sql", "ALTER TABLE t ADD c INT;");
        write(repo, "src/main/resources/dev/sample-data.sql", "INSERT INTO blogs VALUES ('Bài mẫu');");
        write(repo, "src/test/resources/assistant/live-kb-snapshot.json", "{\"title\": \"Cẩm nang\"}");
        write(repo, "src/main/resources/static/pages/a.html", "<p>Trang</p>");
        write(repo, "src/main/resources/static/assets/js/a.js", "x = 'Chuỗi';");
        write(repo, "src/main/resources/static/assets/css/a.css", "a { content: 'không đọc'; }");
        write(repo, "src/main/resources/static/node_modules/lib/b.js", "x = 'không đọc';");
        write(repo, "src/main/resources/static/uploads/c.js", "x = 'không đọc';");
        write(repo, "target/classes/static/d.js", "x = 'không đọc';");

        List<CorpusText> texts = CorpusSources.repositoryTexts(repo);
        assertThat(texts).extracting(CorpusText::path).containsExactly(
                "CLAUDE.md",
                "docs/b/notes.md",
                "src/main/resources/db/migration/V1__init.sql",
                "src/main/resources/dev/sample-data.sql",
                "src/main/resources/static/assets/js/a.js",
                "src/main/resources/static/pages/a.html",
                "src/test/resources/assistant/live-kb-snapshot.json");
        assertThat(texts).extracting(CorpusText::text).containsExactly(
                "# Senpai ơi\nGhi chú của nhóm.", "Tài liệu", "Kinh nghiệm\nY tế\nNhà ở", "Bài mẫu", "Chuỗi", "Trang",
                "Cẩm nang");
    }

    private static void write(Path root, String path, String content) throws IOException {
        Path file = root.resolve(path);
        Files.createDirectories(file.getParent());
        Files.writeString(file, content, StandardCharsets.UTF_8);
    }

    // ---------------------------------------------------------------- a repository shaped like the real one

    @Test
    void readsTheFakeRepositoryInPathOrderWithoutV10() {
        assertThat(fakeTexts).extracting(CorpusText::path).containsExactly(
                "CLAUDE.md",
                "docs/assistant/assistant-design.md",
                "src/main/resources/db/migration/V19__guides.sql",
                "src/main/resources/db/migration/V6__keywords.sql",
                "src/main/resources/dev/sample-data.sql",
                "src/main/resources/static/assets/js/components/site-header.js",
                "src/main/resources/static/pages/emergency.html",
                "src/test/resources/assistant/live-kb-snapshot.json");
    }

    @Test
    void decodesTheKnowledgeBaseSnapshot() {
        assertThat(fake.get("src/test/resources/assistant/live-kb-snapshot.json"))
                .isEqualTo("2026-12-07\nNhật Bản\nKhai báo hải quan\nkhi nhập cảnh");
    }

    @Test
    void keepsTheStringsOfScriptsAndNotTheirComments() {
        String header = fake.get("src/main/resources/static/assets/js/components/site-header.js");
        assertThat(header).contains("Khẩn cấp", "Khẩn cấp: số gọi cứu hộ, cảnh sát, cấp cứu", "Bản đồ")
                .doesNotContain("the help numbers", "Header of every page", "block", "class=\"who\"", "em-btn", "0-9");
    }

    @Test
    void keepsTheVisibleTextOfPages() {
        String page = fake.get("src/main/resources/static/pages/emergency.html");
        assertThat(page).contains("Khẩn cấp – Senpai ơi", "Số khẩn cấp ở Nhật Bản", "Gọi 110 và 119 miễn phí",
                        "Gọi cảnh sát 110")
                .doesNotContainPattern("<[A-Za-z/!]")
                .doesNotContain("emergency-sw.js", "không phải chữ", "the help numbers", "lead", "&nbsp;");
    }

    @Test
    void decodesHexTextAndSkipsHexThatIsNotText() {
        assertThat(fake.get("src/main/resources/db/migration/V19__guides.sql"))
                .isEqualTo("Y tế\nNhà ở\nSinh hoạt\n0x4e68");
    }

    @Test
    void keepsTheSqlLiteralsAndTheDocuments() {
        assertThat(fake.get("src/main/resources/db/migration/V6__keywords.sql")).isEqualTo("cờ bạc\nmại dâm");
        assertThat(fake.get("src/main/resources/dev/sample-data.sql"))
                .isEqualTo("Ga Nippori\nO'Hara, Arakawa\nLawson \"Nippori\"");
        assertThat(fake.get("CLAUDE.md")).isEqualTo("# Senpai ơi\nGhi chú: \"Senpai ơi\" là tên ứng dụng.\n");
        assertThat(fake.get("docs/assistant/assistant-design.md")).isEqualTo("## Trợ lý Senpai\nTrả lời từ Cẩm nang.");
    }

    // ---------------------------------------------------------------- the real repository: invariants only

    private static final Set<String> SKIPPED_FOLDERS = Set.of("target", "node_modules", "uploads", ".git");

    /** Whether the path is one the corpus reads: the three single files, or a file type under its folder. */
    private static boolean underAnIncludedRoot(String path) {
        String lower = path.toLowerCase(Locale.ROOT);
        if (Stream.of(path.split("/")).anyMatch(SKIPPED_FOLDERS::contains)) {
            return false;
        }
        return path.equals("CLAUDE.md") || path.equals("src/main/resources/dev/sample-data.sql")
                || path.equals("src/test/resources/assistant/live-kb-snapshot.json")
                || path.startsWith("src/main/resources/db/migration/") && lower.endsWith(".sql")
                || path.startsWith("src/main/resources/static/") && (lower.endsWith(".html") || lower.endsWith(".js"))
                || path.startsWith("docs/") && lower.endsWith(".md");
    }

    @Test
    void readsTheRealRepositoryByTheSameRules() {
        List<String> paths = repository.stream().map(CorpusText::path).toList();
        assertThat(paths).isNotEmpty().isSorted().doesNotHaveDuplicates()
                .noneMatch(p -> p.equals("src/main/resources/db/migration/V10__japan_areas.sql")
                        || p.endsWith("/V10__japan_areas.sql"))
                .contains("src/main/resources/db/migration/V1__init_schema.sql",
                        "src/main/resources/db/migration/V5__prostitution_gambling_keywords.sql",
                        "src/main/resources/db/migration/V6__general_prostitution_gambling_keywords.sql",
                        "src/main/resources/db/migration/V19__local_faq_and_guide_test_data.sql");
        assertThat(repository).allSatisfy(t -> {
            assertThat(t.path()).doesNotContain("\\").satisfies(p -> assertThat(underAnIncludedRoot(p)).isTrue());
            assertThat(Path.of(t.path())).isRegularFile();
            assertThat(t.text()).isNotBlank().doesNotContain("\r");
        });
    }

    @Test
    void decodesTheHexTextOfV19() throws IOException {
        String path = "src/main/resources/db/migration/V19__local_faq_and_guide_test_data.sql";
        String text = byPath.get(path);
        int quotedOnly = String.join("\n", SqlStrings.literals(Files.readString(Path.of(path)))).length();
        System.out.printf("[CorpusSourcesTest] V19: %,d characters with hex literals, %,d from quoted strings only%n",
                text.length(), quotedOnly);
        assertThat(text).contains("Y tế", "Nhà ở", "Sinh hoạt", "Thủ tục", "Học tập", "Đi lại", "Việc làm",
                "Ngôn ngữ và giao tiếp");
        assertThat(text.length()).isGreaterThan(20_000).isGreaterThan(10 * quotedOnly);
    }

    @Test
    void keepsTheLiteralsOfThePushedKeywordMigrations() {
        assertThat(byPath.get("src/main/resources/db/migration/V1__init_schema.sql")).contains("vay nóng");
        assertThat(byPath.get("src/main/resources/db/migration/V5__prostitution_gambling_keywords.sql"))
                .contains("パパ活");
        assertThat(byPath.get("src/main/resources/db/migration/V6__general_prostitution_gambling_keywords.sql"))
                .contains("cờ bạc\n").doesNotContain("Left out on purpose");
        Map<String, Integer> sizes = repository.stream()
                .collect(Collectors.toMap(t -> t.path().replaceAll("^(src/main/resources/[^/]+|[^/]+).*", "$1"),
                        t -> t.text().length(), Integer::sum));
        System.out.println("[CorpusSourcesTest] characters by source: " + new TreeMap<>(sizes));
        assertThat(sizes.values()).allSatisfy(size -> assertThat(size).isPositive());
    }
}
