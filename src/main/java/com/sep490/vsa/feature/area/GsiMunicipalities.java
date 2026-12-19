package com.sep490.vsa.feature.area;

import com.fasterxml.jackson.databind.JsonNode;
import com.sep490.vsa.common.http.WindowsTrust;
import com.sep490.vsa.feature.place.ApiUsageCounter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.client.RestClient;

import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;
import java.util.regex.Pattern;

/**
 * The municipality of a point from the reverse geocoder of 国土地理院 (GSI), the one 地理院地図 uses: free, no key,
 * {@code LonLatToAddress?lat=&lon=} → {@code {"results":{"muniCd":"13121","lv01Nm":"舎人一丁目"}}}, {@code {}} in the
 * sea and outside Japan. Only the coordinates of a place (or of the point a member picked) are sent, never who asks.
 * <p>
 * Answers are kept {@value #KEEP_MS} ms per point (rounded to about 1 m; the boundaries hardly ever change). After a
 * failure (no answer within the timeout, an error status, an answer that is not the expected JSON) the service is not
 * asked for {@value #PAUSE_MS} ms, and the callers use the nearest point meanwhile. Every request sent is counted in
 * {@code usage_counters} as {@value #USAGE}.
 */
public class GsiMunicipalities implements Municipalities {

    public static final String USAGE = "GSI_REVERSE_GEOCODE";
    static final long KEEP_MS = 24 * 60 * 60 * 1000L;
    static final long PAUSE_MS = 2 * 60 * 1000L;
    static final int KEEP_MAX = 10_000;

    private static final Logger log = LoggerFactory.getLogger(GsiMunicipalities.class);
    private static final Pattern CODE = Pattern.compile("\\d{4,5}");

    private final RestClient client;
    private final String template;
    private final ApiUsageCounter usage;
    private final LongSupplier nowMs;
    private final Map<String, Kept> kept = new ConcurrentHashMap<>();
    private volatile long downUntil;

    private record Kept(Optional<String> code, long at) {
    }

    /** @param url e.g. https://mreversegeocoder.gsi.go.jp/reverse-geocoder/LonLatToAddress */
    public GsiMunicipalities(String url, String userAgent, ApiUsageCounter usage) {
        this(url, userAgent, usage, System::currentTimeMillis);
    }

    GsiMunicipalities(String url, String userAgent, ApiUsageCounter usage, LongSupplier nowMs) {
        this.client = RestClient.builder()
                .requestFactory(WindowsTrust.requestFactory(3_000, 4_000))
                .defaultHeader("User-Agent", userAgent)
                .defaultHeader("Accept", "application/json")
                .build();
        this.template = url + "?lat={lat}&lon={lon}";
        this.usage = usage;
        this.nowMs = nowMs;
    }

    @Override
    public Optional<String> codeAt(double lat, double lng) {
        long now = nowMs.getAsLong();
        String key = String.format(Locale.ROOT, "%.5f,%.5f", lat, lng);
        Kept known = kept.get(key);
        if (known != null && now - known.at() < KEEP_MS) {
            return known.code();
        }
        if (now < downUntil) {
            return Optional.empty();
        }
        Optional<String> code;
        try {
            usage.count(USAGE);
            JsonNode answer = client.get()
                    .uri(template, String.format(Locale.ROOT, "%.6f", lat), String.format(Locale.ROOT, "%.6f", lng))
                    .retrieve()
                    .body(JsonNode.class);
            code = read(answer);
        } catch (RuntimeException e) {
            downUntil = now + PAUSE_MS;
            log.warn("GSI reverse geocoder failed ({}); areas come from the nearest point for {} s.",
                    e.getClass().getSimpleName() + ": " + e.getMessage(), PAUSE_MS / 1000);
            return Optional.empty();
        }
        if (kept.size() >= KEEP_MAX) {
            kept.clear();
        }
        kept.put(key, new Kept(code, now));
        return code;
    }

    /**
     * The 5-digit code (zero-padded, "1101" → "01101"); empty for {@code {}} or a result without a code; an answer
     * that is not a JSON object is a failure.
     */
    static Optional<String> read(JsonNode answer) {
        if (answer == null || !answer.isObject()) {
            throw new IllegalStateException("not a JSON object");
        }
        String code = answer.path("results").path("muniCd").asText("").strip();
        if (!CODE.matcher(code).matches()) {
            return Optional.empty();
        }
        return Optional.of(code.length() == 4 ? "0" + code : code);
    }
}
