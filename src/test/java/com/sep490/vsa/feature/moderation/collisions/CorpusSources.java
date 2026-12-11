package com.sep490.vsa.feature.moderation.collisions;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;

/**
 * The Vietnamese text of the repository that users and the team write, as frequency material for the keyword
 * collision tool (which readings of a keyword's unaccented letters are common Vietnamese):
 * <ul>
 *   <li>the text literals ({@link SqlStrings#textLiterals}: quoted strings and hex literals holding UTF-8, the way V19
 *       stores its guides and FAQ) of every Flyway migration but {@code V10__japan_areas.sql} (Japanese place names
 *       in romaji would skew the counts) and of {@code dev/sample-data.sql};</li>
 *   <li>the string values (not the keys) of {@code assistant/live-kb-snapshot.json}: the guides and FAQ entries of
 *       senpaioi.com;</li>
 *   <li>the visible text of {@code static/**}{@code /*.html} and the string literals of {@code static/**}{@code /*.js}
 *       (markup inside a JS string is reduced to its visible text as well);</li>
 *   <li>{@code docs/**}{@code /*.md} and {@code CLAUDE.md} as plain text.</li>
 * </ul>
 * Nothing is read under {@code target}, {@code node_modules}, {@code uploads} or {@code .git}, and no images. Pieces
 * of one file (literals, text between tags) are joined with "\n" so they never run into each other; line ends are
 * "\n". Files are listed by their path relative to the repository (forward slashes), in {@link String#compareTo}
 * order; a file without any text is left out, and a missing source is simply absent.
 */
public final class CorpusSources {

    private CorpusSources() {
    }

    /** One file's text; {@code path} is relative to the repository root, with forward slashes. */
    public record CorpusText(String path, String text) {
    }

    static final String MIGRATIONS = "src/main/resources/db/migration";
    static final String SAMPLE_DATA = "src/main/resources/dev/sample-data.sql";
    static final String KB_SNAPSHOT = "src/test/resources/assistant/live-kb-snapshot.json";
    static final String STATIC = "src/main/resources/static";
    static final String DOCS = "docs";
    static final String PROJECT_NOTES = "CLAUDE.md";
    static final Set<String> SKIPPED_MIGRATIONS = Set.of("V10__japan_areas.sql");
    static final Set<String> SKIPPED_FOLDERS = Set.of("target", "node_modules", "uploads", ".git");

    /** See the class comment. */
    public static List<CorpusText> repositoryTexts(Path repoRoot) throws IOException {
        Map<String, Path> files = new TreeMap<>();
        for (Path file : files(repoRoot.resolve(MIGRATIONS), ".sql")) {
            if (!SKIPPED_MIGRATIONS.contains(file.getFileName().toString())) {
                files.put(relative(repoRoot, file), file);
            }
        }
        for (String single : List.of(SAMPLE_DATA, KB_SNAPSHOT, PROJECT_NOTES)) {
            Path file = repoRoot.resolve(single);
            if (Files.isRegularFile(file)) {
                files.put(single, file);
            }
        }
        for (Path file : files(repoRoot.resolve(STATIC), ".html", ".js")) {
            files.put(relative(repoRoot, file), file);
        }
        for (Path file : files(repoRoot.resolve(DOCS), ".md")) {
            files.put(relative(repoRoot, file), file);
        }
        List<CorpusText> texts = new ArrayList<>();
        for (Map.Entry<String, Path> entry : files.entrySet()) {
            String text = extract(entry.getKey(), read(entry.getValue()));
            if (!text.isBlank()) {
                texts.add(new CorpusText(entry.getKey(), text));
            }
        }
        return texts;
    }

    private static String extract(String path, String content) {
        String lower = path.toLowerCase(Locale.ROOT);
        String text;
        if (lower.endsWith(".sql")) {
            text = String.join("\n", SqlStrings.textLiterals(content));
        } else if (lower.endsWith(".json")) {
            text = String.join("\n", jsonStrings(content));
        } else if (lower.endsWith(".html")) {
            text = htmlText(content);
        } else if (lower.endsWith(".js")) {
            text = jsText(content);
        } else {
            text = content;
        }
        return text.replace("\r\n", "\n").replace('\r', '\n');
    }

    /** The string literals of a script, markup in them reduced to its visible text, one per line. */
    static String jsText(String js) {
        List<String> pieces = new ArrayList<>();
        for (String literal : jsStrings(js)) {
            String piece = MARKUP.matcher(literal).find() ? htmlText(literal, true) : literal.strip();
            if (!piece.isBlank()) {
                pieces.add(piece);
            }
        }
        return String.join("\n", pieces);
    }

    private static final Pattern MARKUP = Pattern.compile("<[A-Za-z/!]");

    // ---------------------------------------------------------------- JSON

    /**
     * The string values of a JSON text in order, keys left out (a string followed by {@code :}), every escape decoded
     * ({@code \"} {@code \\} {@code \/} {@code \b} {@code \f} {@code \n} {@code \r} {@code \t} {@code \}{@code uXXXX},
     * surrogate pairs giving one code point). Not a validator: broken input never throws; an unknown escape keeps its
     * character, an unterminated string ends at the end of the input.
     */
    static List<String> jsonStrings(String json) {
        List<String> values = new ArrayList<>();
        int n = json.length();
        int i = 0;
        while (i < n) {
            if (json.charAt(i) != '"') {
                i++;
                continue;
            }
            StringBuilder value = new StringBuilder();
            i = readJsonString(json, i, value);
            int next = i;
            while (next < n && Character.isWhitespace(json.charAt(next))) {
                next++;
            }
            if (next >= n || json.charAt(next) != ':') {
                values.add(value.toString());
            }
        }
        return values;
    }

    private static int readJsonString(String json, int i, StringBuilder out) {
        int n = json.length();
        i++;
        while (i < n) {
            char c = json.charAt(i);
            if (c == '"') {
                return i + 1;
            }
            if (c != '\\' || i + 1 >= n) {
                out.append(c);
                i++;
                continue;
            }
            char e = json.charAt(i + 1);
            i += 2;
            switch (e) {
                case 'b' -> out.append('\b');
                case 'f' -> out.append('\f');
                case 'n' -> out.append('\n');
                case 'r' -> out.append('\r');
                case 't' -> out.append('\t');
                case 'u' -> {
                    int code = hex(json, i, 4);
                    if (code >= 0) {
                        out.append((char) code); // a surrogate pair is two \\u escapes, appended one after the other
                        i += 4;
                    } else {
                        out.append('u');
                    }
                }
                default -> out.append(e); // \" \\ \/ and anything else
            }
        }
        return n;
    }

    /** The value of {@code digits} hex digits at {@code i}, or -1. */
    private static int hex(String s, int i, int digits) {
        if (i + digits > s.length()) {
            return -1;
        }
        int value = 0;
        for (int k = i; k < i + digits; k++) {
            int d = Character.digit(s.charAt(k), 16);
            if (d < 0) {
                return -1;
            }
            value = value * 16 + d;
        }
        return value;
    }

    // ---------------------------------------------------------------- HTML

    /** Formatting tags that stand inside a sentence: they become a space; every other tag ends a piece of text. */
    private static final Set<String> INLINE_TAGS = Set.of("b", "strong", "em", "i", "u", "s", "mark", "small",
            "code", "kbd", "abbr", "sub", "sup", "q", "cite", "dfn", "var", "samp");

    /** Attributes whose value is text people read (tooltips, alternatives, hints, screen reader labels). */
    private static final Set<String> TEXT_ATTRIBUTES = Set.of("title", "alt", "placeholder", "aria-label");

    private static final Map<String, String> ENTITIES = Map.ofEntries(
            Map.entry("amp", "&"), Map.entry("lt", "<"), Map.entry("gt", ">"), Map.entry("quot", "\""),
            Map.entry("apos", "'"), Map.entry("nbsp", " "), Map.entry("copy", "©"), Map.entry("hellip", "…"),
            Map.entry("mdash", "—"), Map.entry("ndash", "–"), Map.entry("middot", "·"), Map.entry("bull", "•"),
            Map.entry("rarr", "→"), Map.entry("larr", "←"), Map.entry("laquo", "«"), Map.entry("raquo", "»"),
            Map.entry("lsquo", "‘"), Map.entry("rsquo", "’"), Map.entry("ldquo", "“"), Map.entry("rdquo", "”"),
            Map.entry("times", "×"));

    /**
     * The text of an HTML page as a browser shows it, one piece per line: tags and comments removed, the content of
     * {@code <script>} and {@code <style>} dropped, whitespace inside a piece collapsed to one space (a line break in
     * the source is a space on screen), entities decoded ({@code &amp; &lt; &gt; &quot; &#39; &apos;}, numeric ones,
     * a few typographic ones; {@code &nbsp;} as a plain space so the words around it stay neighbours; unknown ones
     * kept as written). Formatting tags ({@code <b>}, {@code <em>}…) join their words with a space; any other tag
     * ends a piece, so words of neighbouring blocks, links or labels never become neighbours. The values of
     * {@code title}, {@code alt}, {@code placeholder}, {@code aria-label} and the content of
     * {@code <meta name="description">} are pieces too. A {@code <} not starting a tag is text.
     */
    static String htmlText(String html) {
        return htmlText(html, false);
    }

    /**
     * {@link #htmlText(String)}; with {@code linesBreak} a line end in text or in an attribute value ends a piece
     * instead of being a space (for JS template literals, whose {@code ${…}} parts {@link #jsStrings} turns into
     * line ends).
     */
    static String htmlText(String html, boolean linesBreak) {
        StringBuilder out = new StringBuilder();
        int n = html.length();
        int i = 0;
        while (i < n) {
            char c = html.charAt(i);
            if (c == '<' && html.startsWith("<!--", i)) {
                int end = html.indexOf("-->", i + 4);
                i = end < 0 ? n : end + 3;
                out.append('\n');
            } else if (c == '<' && i + 1 < n && startsTag(html.charAt(i + 1))) {
                i = tag(html, i, out, linesBreak);
            } else if (c == '&') {
                i = entity(html, i, out);
            } else {
                out.append(c == '\n' && linesBreak ? '\n' : Character.isWhitespace(c) ? ' ' : c);
                i++;
            }
        }
        return pieces(out);
    }

    private static boolean startsTag(char c) {
        return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || c == '/' || c == '!' || c == '?';
    }

    /** Reads the tag at {@code i} (and the raw content of script/style), writes what shows; returns the next index. */
    private static int tag(String html, int i, StringBuilder out, boolean linesBreak) {
        int n = html.length();
        int p = i + 1;
        boolean closing = html.charAt(p) == '/';
        if (closing) {
            p++;
        }
        if (p < n && (html.charAt(p) == '!' || html.charAt(p) == '?')) {
            int end = html.indexOf('>', p);
            out.append('\n');
            return end < 0 ? n : end + 1; // <!doctype …>, <?…>
        }
        int nameStart = p;
        while (p < n && (Character.isLetterOrDigit(html.charAt(p)) || html.charAt(p) == '-' || html.charAt(p) == ':')) {
            p++;
        }
        String name = html.substring(nameStart, p).toLowerCase(Locale.ROOT);
        Map<String, String> attributes = new TreeMap<>();
        List<String> texts = new ArrayList<>();
        while (p < n && html.charAt(p) != '>') {
            char c = html.charAt(p);
            if (Character.isWhitespace(c) || c == '/') {
                p++;
                continue;
            }
            int attrStart = p;
            while (p < n && !Character.isWhitespace(html.charAt(p)) && "=>/".indexOf(html.charAt(p)) < 0) {
                p++;
            }
            String attr = html.substring(attrStart, p).toLowerCase(Locale.ROOT);
            if (attr.isEmpty()) {
                p++; // a stray '=': step over it
                continue;
            }
            while (p < n && Character.isWhitespace(html.charAt(p))) {
                p++;
            }
            String value = "";
            if (p < n && html.charAt(p) == '=') {
                p++;
                while (p < n && Character.isWhitespace(html.charAt(p))) {
                    p++;
                }
                int valueStart = p;
                if (p < n && (html.charAt(p) == '"' || html.charAt(p) == '\'')) {
                    char quote = html.charAt(p);
                    int end = html.indexOf(quote, p + 1);
                    value = html.substring(p + 1, end < 0 ? n : end);
                    p = end < 0 ? n : end + 1;
                } else {
                    while (p < n && !Character.isWhitespace(html.charAt(p)) && html.charAt(p) != '>') {
                        p++;
                    }
                    value = html.substring(valueStart, p);
                }
            }
            attributes.putIfAbsent(attr, value);
            if (TEXT_ATTRIBUTES.contains(attr)) {
                texts.add(value);
            }
        }
        p = p < n ? p + 1 : n;
        if (name.equals("meta") && "description".equalsIgnoreCase(attributes.getOrDefault("name", ""))) {
            texts.add(attributes.getOrDefault("content", ""));
        }
        for (String text : texts) {
            out.append('\n');
            StringBuilder decoded = new StringBuilder();
            for (int k = 0; k < text.length(); ) {
                char c = text.charAt(k);
                if (c == '&') {
                    k = entity(text, k, decoded);
                } else {
                    decoded.append(c == '\n' && linesBreak ? '\n' : Character.isWhitespace(c) ? ' ' : c);
                    k++;
                }
            }
            out.append(decoded).append('\n');
        }
        if (!closing && (name.equals("script") || name.equals("style"))) {
            int end = indexOfIgnoreCase(html, "</" + name, p);
            if (end < 0) {
                p = n;
            } else {
                int close = html.indexOf('>', end);
                p = close < 0 ? n : close + 1;
            }
        }
        out.append(INLINE_TAGS.contains(name) ? ' ' : '\n');
        return p;
    }

    /** Decodes the entity at {@code i} into {@code out} (or the bare {@code &}); returns the next index. */
    private static int entity(String s, int i, StringBuilder out) {
        int semi = s.indexOf(';', i + 1);
        if (semi > i + 1 && semi - i <= 12) {
            String body = s.substring(i + 1, semi);
            if (body.startsWith("#")) {
                int code = -1;
                try {
                    code = body.startsWith("#x") || body.startsWith("#X")
                            ? Integer.parseInt(body.substring(2), 16) : Integer.parseInt(body.substring(1));
                } catch (NumberFormatException ignored) {
                    // not a numeric reference: kept as written
                }
                if (code > 0 && code <= Character.MAX_CODE_POINT && (code < 0xD800 || code > 0xDFFF)) {
                    out.appendCodePoint(code);
                    return semi + 1;
                }
            } else if (ENTITIES.containsKey(body)) {
                out.append(ENTITIES.get(body));
                return semi + 1;
            }
        }
        out.append('&');
        return i + 1;
    }

    private static int indexOfIgnoreCase(String s, String part, int from) {
        for (int i = from; i + part.length() <= s.length(); i++) {
            if (s.regionMatches(true, i, part, 0, part.length())) {
                return i;
            }
        }
        return -1;
    }

    /** Splits at "\n", collapses spaces, drops empty pieces, joins with "\n". */
    private static String pieces(CharSequence text) {
        List<String> pieces = new ArrayList<>();
        for (String piece : text.toString().split("\n")) {
            String collapsed = SPACES.matcher(piece).replaceAll(" ").strip();
            if (!collapsed.isEmpty()) {
                pieces.add(collapsed);
            }
        }
        return String.join("\n", pieces);
    }

    private static final Pattern SPACES = Pattern.compile("[\\s\\u00A0]+");

    // ---------------------------------------------------------------- JavaScript

    /** Words after which a {@code /} starts a regular expression rather than a division. */
    private static final Set<String> BEFORE_EXPRESSION = Set.of("return", "typeof", "instanceof", "in", "of", "new",
            "delete", "void", "throw", "case", "do", "else", "yield", "await");

    /**
     * The string literals of a script in source order: {@code '…'} and {@code "…"} strings and the text of template
     * literals (each {@code ${…}} becomes a line end, so the text around it never joins; strings inside it are
     * literals of their own, listed after the template that holds them), escapes decoded ({@code \n \t \r \b \f \v
     * \0}, {@code \xHH}, {@code \}{@code uXXXX}, {@code \}{@code u{…}}, line continuations; any other escaped
     * character stands for itself), CR LF in templates read as LF. Comments ({@code //}, {@code /* *}{@code /}) and
     * regular expression literals are skipped.
     *
     * <p>Limits (a tokenizer, not a parser): a {@code /} is taken for a regular expression after an operator, an
     * opening bracket, a comma or semicolon, {@code }} or a keyword such as {@code return}, and for a division after a
     * name, a number, {@code )} or {@code ]}; when a regular expression is not closed on its line the {@code /} is
     * read as a division. So {@code if (x) /re/.test(s)} (a regex after {@code )}) is misread as divisions, which
     * matters only when the regex holds a quote; {@code x++ / y} is read right thanks to the line rule. A plain string
     * left open at the end of its line ends there (it cannot span lines); an unterminated template or comment ends
     * at the end of the input. Never throws.
     */
    static List<String> jsStrings(String js) {
        JsScanner scanner = new JsScanner(js);
        scanner.code(false);
        return scanner.literals;
    }

    /** One pass over a script; templates call {@link #code} recursively for their {@code ${…}} parts. */
    private static final class JsScanner {
        private final String src;
        private final int n;
        private int pos;
        private boolean regexAllowed = true;
        private final List<String> literals = new ArrayList<>();

        JsScanner(String src) {
            this.src = src;
            this.n = src.length();
        }

        /** Scans code; with {@code untilBrace}, returns after the {@code }} closing a template's {@code ${}. */
        void code(boolean untilBrace) {
            int depth = 0;
            while (pos < n) {
                char c = src.charAt(pos);
                char next = pos + 1 < n ? src.charAt(pos + 1) : '\0';
                if (c == '\'' || c == '"') {
                    literals.add(string(c));
                    regexAllowed = false;
                } else if (c == '`') {
                    template();
                    regexAllowed = false;
                } else if (c == '/' && next == '/') {
                    int end = src.indexOf('\n', pos);
                    pos = end < 0 ? n : end;
                } else if (c == '/' && next == '*') {
                    int end = src.indexOf("*/", pos + 2);
                    pos = end < 0 ? n : end + 2;
                } else if (c == '/') {
                    if (!(regexAllowed && regex())) {
                        pos++;
                        regexAllowed = true; // a division: an operand follows
                    } else {
                        regexAllowed = false;
                    }
                } else if (c == '{') {
                    depth++;
                    pos++;
                    regexAllowed = true;
                } else if (c == '}') {
                    pos++;
                    if (untilBrace && depth == 0) {
                        return;
                    }
                    depth--;
                    regexAllowed = true;
                } else if (Character.isWhitespace(c)) {
                    pos++;
                } else if (Character.isJavaIdentifierPart(c) || c == '#') {
                    int start = pos;
                    pos++;
                    while (pos < n && Character.isJavaIdentifierPart(src.charAt(pos))) {
                        pos++;
                    }
                    regexAllowed = BEFORE_EXPRESSION.contains(src.substring(start, pos));
                } else {
                    pos++;
                    regexAllowed = c != ')' && c != ']';
                }
            }
        }

        /** A quoted string at {@code pos}; it ends at its quote, or unterminated at the end of the line. */
        private String string(char quote) {
            StringBuilder out = new StringBuilder();
            pos++;
            while (pos < n) {
                char c = src.charAt(pos);
                if (c == quote) {
                    pos++;
                    break;
                }
                if (c == '\n' || c == '\r') {
                    break; // unterminated: the line end is code again
                }
                if (c == '\\') {
                    escape(out);
                } else {
                    out.append(c);
                    pos++;
                }
            }
            return out.toString();
        }

        /** A template literal at {@code pos}; its slot in {@link #literals} is taken before the strings inside. */
        private void template() {
            int slot = literals.size();
            literals.add("");
            StringBuilder out = new StringBuilder();
            pos++;
            while (pos < n) {
                char c = src.charAt(pos);
                if (c == '`') {
                    pos++;
                    break;
                }
                if (c == '\\') {
                    escape(out);
                } else if (c == '$' && pos + 1 < n && src.charAt(pos + 1) == '{') {
                    pos += 2;
                    out.append('\n');
                    regexAllowed = true;
                    code(true);
                } else if (c == '\r') {
                    out.append('\n');
                    pos += pos + 1 < n && src.charAt(pos + 1) == '\n' ? 2 : 1;
                } else {
                    out.append(c);
                    pos++;
                }
            }
            literals.set(slot, out.toString());
        }

        /** Decodes the escape at {@code pos} (a backslash) into {@code out}. */
        private void escape(StringBuilder out) {
            if (pos + 1 >= n) {
                pos = n;
                return;
            }
            char e = src.charAt(pos + 1);
            pos += 2;
            switch (e) {
                case 'n' -> out.append('\n');
                case 't' -> out.append('\t');
                case 'r' -> out.append('\r');
                case 'b' -> out.append('\b');
                case 'f' -> out.append('\f');
                case 'v' -> out.append('\u000B');
                case '0' -> out.append('\0');
                case 'x' -> {
                    int code = hex(src, pos, 2);
                    if (code >= 0) {
                        out.append((char) code);
                        pos += 2;
                    } else {
                        out.append('x');
                    }
                }
                case 'u' -> unicodeEscape(out);
                case '\r' -> {
                    if (pos < n && src.charAt(pos) == '\n') {
                        pos++; // line continuation over CR LF
                    }
                }
                case '\n', ' ', ' ' -> {
                    // line continuation: nothing
                }
                default -> out.append(e);
            }
        }

        private void unicodeEscape(StringBuilder out) {
            if (pos < n && src.charAt(pos) == '{') {
                int close = src.indexOf('}', pos);
                if (close > pos + 1 && close - pos <= 7) {
                    int code = hex(src, pos + 1, close - pos - 1);
                    if (code >= 0 && code <= Character.MAX_CODE_POINT) {
                        out.appendCodePoint(code);
                        pos = close + 1;
                        return;
                    }
                }
                out.append('u');
                return;
            }
            int code = hex(src, pos, 4);
            if (code >= 0) {
                out.append((char) code);
                pos += 4;
            } else {
                out.append('u');
            }
        }

        /** Skips a regular expression literal at {@code pos} if one closes on this line; false (pos kept) otherwise. */
        private boolean regex() {
            boolean inClass = false;
            for (int i = pos + 1; i < n; i++) {
                char c = src.charAt(i);
                if (c == '\n' || c == '\r') {
                    return false;
                }
                if (c == '\\') {
                    i++;
                } else if (inClass) {
                    inClass = c != ']';
                } else if (c == '[') {
                    inClass = true;
                } else if (c == '/') {
                    i++;
                    while (i < n && Character.isJavaIdentifierPart(src.charAt(i))) {
                        i++;
                    }
                    pos = i;
                    return true;
                }
            }
            return false;
        }
    }

    // ---------------------------------------------------------------- files

    /** Regular files under {@code root} with one of the extensions (lower case), skipping the excluded folders. */
    private static List<Path> files(Path root, String... extensions) throws IOException {
        List<Path> found = new ArrayList<>();
        if (!Files.isDirectory(root)) {
            return found;
        }
        Files.walkFileTree(root, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                Path name = dir.getFileName();
                return name != null && SKIPPED_FOLDERS.contains(name.toString()) && !dir.equals(root)
                        ? FileVisitResult.SKIP_SUBTREE : FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                String name = file.getFileName().toString().toLowerCase(Locale.ROOT);
                for (String extension : extensions) {
                    if (attrs.isRegularFile() && name.endsWith(extension)) {
                        found.add(file);
                        break;
                    }
                }
                return FileVisitResult.CONTINUE;
            }
        });
        return found;
    }

    private static String relative(Path root, Path file) {
        return root.relativize(file).toString().replace('\\', '/');
    }

    private static String read(Path file) throws IOException {
        String text = new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
        return text.startsWith("﻿") ? text.substring(1) : text;
    }
}
