package com.sep490.vsa.feature.emergency;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** The pure helpers of {@link EmergencyService}: the dial string, tidied text and source addresses. */
class EmergencyServiceTest {

    @Test
    void dialStringDropsSeparatorsAndFullwidthForms() {
        assertThat(EmergencyService.dialOf(null, "03-3466-3311")).isEqualTo("0334663311");
        assertThat(EmergencyService.dialOf("", "(03) 3466 3311")).isEqualTo("0334663311");
        assertThat(EmergencyService.dialOf(null, "０３－３４６６－３３１１")).isEqualTo("0334663311");
        assertThat(EmergencyService.dialOf(null, "03ー3466ー3311")).isEqualTo("0334663311");
        assertThat(EmergencyService.dialOf(null, "＃７１１９")).isEqualTo("#7119");
        assertThat(EmergencyService.dialOf(null, "+81-90-4769-6789")).isEqualTo("+819047696789");
        assertThat(EmergencyService.dialOf(" 110 ", "Cảnh sát 110")).isEqualTo("110");
    }

    @Test
    void aTypedDialWinsAndWrongOnesAreRefused() {
        assertThat(EmergencyService.dialOf("072-221-6666", "+81-72-221-6666 (tổng đài)")).isEqualTo("0722216666");
        assertThat(EmergencyService.dialOf("12a", "110")).isNull();
        assertThat(EmergencyService.dialOf("1", "110")).isNull();
        assertThat(EmergencyService.dialOf("1+1", "110")).isNull();
        assertThat(EmergencyService.dialOf("1".repeat(21), "110")).isNull();
        assertThat(EmergencyService.dialOf("1".repeat(20), "110")).isEqualTo("1".repeat(20));
        // Taken from the shown text only when it holds one number (and something to dial at all)
        assertThat(EmergencyService.dialOf(null, "0120-339-266 (03-6233-9266)")).isNull();
        assertThat(EmergencyService.dialOf(null, "Cảnh sát 110")).isNull();
        assertThat(EmergencyService.dialOf(null, null)).isNull();
    }

    @Test
    void textIsTidiedBeforeItIsStored() {
        assertThat(EmergencyService.tidy(null)).isNull();
        assertThat(EmergencyService.tidy(" \t\n ")).isNull();
        assertThat(EmergencyService.tidy("  Cảnh\u00A0 sát\n\t110 ")).isEqualTo("Cảnh sát 110");
        assertThat(EmergencyService.tidy("Y\u200B tế\u2060")).isEqualTo("Y tế");
        // Letters typed as a base letter plus combining marks are stored composed (NFC)
        assertThat(EmergencyService.tidy("Cảnh sát")).isEqualTo("Cảnh sát");
    }

    @Test
    void onlyAbsoluteWebAddressesAreSources() {
        assertThat(EmergencyService.isWebAddress("https://www.fdma.go.jp/mission/enrichment/appropriate/appropriate007.html")).isTrue();
        assertThat(EmergencyService.isWebAddress("http://example.jp/")).isTrue();
        assertThat(EmergencyService.isWebAddress("HTTPS://EXAMPLE.JP/a?b=c#d")).isTrue();
        assertThat(EmergencyService.isWebAddress("javascript:alert(1)")).isFalse();
        assertThat(EmergencyService.isWebAddress("ftp://example.jp/")).isFalse();
        assertThat(EmergencyService.isWebAddress("/guides/43")).isFalse();
        assertThat(EmergencyService.isWebAddress("https://")).isFalse();
        assertThat(EmergencyService.isWebAddress("https://exa mple.jp/")).isFalse();
        assertThat(EmergencyService.isWebAddress("data:text/html,hi")).isFalse();
        // signs an address never holds raw (a browser's copy writes them %22, %3C…): the page could not link it safely
        assertThat(EmergencyService.isWebAddress("https://example.jp/a?b=\"c\"")).isFalse();
        assertThat(EmergencyService.isWebAddress("https://example.jp/<script>")).isFalse();
        assertThat(EmergencyService.isWebAddress("https://example.jp/a?b=%22c%22")).isTrue();
        // Japanese paths as a browser shows them are kept
        assertThat(EmergencyService.isWebAddress("https://www.moj.go.jp/isa/相談.html")).isTrue();
    }
}
