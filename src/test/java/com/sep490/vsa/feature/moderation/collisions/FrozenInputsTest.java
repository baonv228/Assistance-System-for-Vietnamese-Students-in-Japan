package com.sep490.vsa.feature.moderation.collisions;

import com.sep490.vsa.feature.moderation.collisions.CorpusSources.CorpusText;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The frozen inputs are what the pinned tests were written against, and fail clearly when they are not there. */
class FrozenInputsTest {

    /**
     * The corpus and everyday list the pins were made on: a change to a fixture shows here first, before the
     * readings, tiers, verdicts and the oracle recall it would move. A new text goes into a new file (see the
     * fixtures' headers).
     */
    @Test
    void theCorpusIsTheOneThePinsWereMadeOn() throws IOException {
        List<CorpusText> corpus = FrozenInputs.corpus();
        assertThat(corpus).extracting(CorpusText::path).containsExactly(
                "src/test/resources/moderation/collisions/kb-text.txt",
                "src/test/resources/moderation/collisions/everyday-text.txt");
        assertThat(corpus.get(0).text()).isEqualTo(FrozenInputs.kbText()).hasSize(61_620).doesNotContain("\r")
                .startsWith("2026-12-07T17:16:48.134Z\nhttps://senpaioi.com\n");
        assertThat(sha256(corpus.get(0).text()))
                .isEqualTo("21267758d5a694d854050efc9378432ad538c9ad54bc97b1ab6dac2529a52f92");
        assertThat(corpus.get(1).text()).hasSize(8_472).doesNotContain("\r").doesNotStartWith("#");
        assertThat(sha256(corpus.get(1).text()))
                .isEqualTo("6d8be452a877a7d02e5d97f05fe5e4e52cd57be41d2d90aeb6decb4cf94234cd");
        assertThat(FrozenInputs.everydayPhrases()).hasSize(44).startsWith("có bác nào").endsWith("風俗営業等の従事");
        assertThat(FrozenInputs.oraclePhrases()).hasSize(39).startsWith("có bác nào").endsWith("đi khách sạn");
    }

    /** The header is the leading run of "#" lines; a later line starting with "#" is text (a Markdown heading). */
    @Test
    void onlyTheLeadingCommentLinesAreTheHeader(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("text.txt");
        Files.writeString(file, "# header\r\n# more\r\nfirst\r\n## Bước 1\r\n\r\nlast\r\n", StandardCharsets.UTF_8);
        assertThat(FrozenInputs.withoutHeader(file)).isEqualTo("first\n## Bước 1\n\nlast");
        Files.writeString(file, "# only a header\n", StandardCharsets.UTF_8);
        assertThat(FrozenInputs.withoutHeader(file)).isEmpty();
    }

    /** A pushed migration the frozen keywords need is never renamed or deleted; if it is, the message says why. */
    @Test
    void aMissingMigrationFailsNamingFrozenInputs(@TempDir Path dir) throws IOException {
        Path from = Files.createDirectories(dir.resolve("from"));
        Files.writeString(from.resolve("V1__init_schema.sql"), "SELECT 1;", StandardCharsets.UTF_8);
        assertThatThrownBy(() -> FrozenInputs.migrations(from, dir.resolve("to")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("FrozenInputs needs the pushed migration V5__prostitution_gambling_keywords.sql")
                .hasMessageContaining("FrozenInputs.MIGRATION_FILES");
        assertThat(FrozenInputs.migrations(dir.resolve("copy"))).isDirectoryContaining("glob:**/V6__*.sql");
    }

    private static String sha256(String text) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
