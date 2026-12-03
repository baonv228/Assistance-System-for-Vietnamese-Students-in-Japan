package com.sep490.vsa.feature.area;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;

/** The GSI reverse geocoder client against a server on this PC that answers like GSI (nothing reaches the internet). */
class GsiMunicipalitiesTest {

    private HttpServer server;
    private final List<String> queries = new CopyOnWriteArrayList<>();
    private final List<String> counted = new CopyOnWriteArrayList<>();
    private final AtomicLong now = new AtomicLong(1_000_000L);
    private volatile int status = 200;
    private volatile String body = "{}";
    private GsiMunicipalities gsi;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/reverse-geocoder/LonLatToAddress", exchange -> {
            queries.add(exchange.getRequestURI().getQuery());
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json; charset=utf-8");
            exchange.sendResponseHeaders(status, bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        });
        server.start();
        gsi = new GsiMunicipalities("http://127.0.0.1:" + server.getAddress().getPort()
                + "/reverse-geocoder/LonLatToAddress", "SenpaiOi test", counted::add, now::get);
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    @Test
    void theMunicipalityCodeOfAPointIsReadAndKept() {
        body = "{\"results\":{\"muniCd\":\"13121\",\"lv01Nm\":\"舎人一丁目\"}}";
        assertThat(gsi.codeAt(35.805663, 139.770116)).contains("13121");
        assertThat(queries).containsExactly("lat=35.805663&lon=139.770116");
        assertThat(counted).containsExactly(GsiMunicipalities.USAGE);

        // The same point (to about 1 m) is answered from memory for a day, then asked again
        body = "{\"results\":{\"muniCd\":\"11221\",\"lv01Nm\":\"x\"}}";
        assertThat(gsi.codeAt(35.8056631, 139.7701159)).contains("13121");
        assertThat(queries).hasSize(1);
        now.addAndGet(GsiMunicipalities.KEEP_MS);
        assertThat(gsi.codeAt(35.805663, 139.770116)).contains("11221");
        assertThat(queries).hasSize(2);
        assertThat(counted).hasSize(2);
    }

    @Test
    void aShortCodeIsPaddedAndTheSeaHasNone() {
        body = "{\"results\":{\"muniCd\":\"1101\",\"lv01Nm\":\"北一条西二丁目\"}}";
        assertThat(gsi.codeAt(43.0621, 141.3544)).contains("01101");
        body = "{}";
        assertThat(gsi.codeAt(35.0, 140.5)).isEmpty();
        body = "{\"results\":{\"muniCd\":\"\",\"lv01Nm\":\"－\"}}";
        assertThat(gsi.codeAt(35.1, 140.6)).isEmpty();
        // Answered: the service is asked again for the next point
        body = "{\"results\":{\"muniCd\":\"47201\",\"lv01Nm\":\"泉崎一丁目\"}}";
        assertThat(gsi.codeAt(26.2124, 127.6809)).contains("47201");
        assertThat(queries).hasSize(4);
    }

    @Test
    void afterAFailureTheServiceRestsAWhile() {
        status = 503;
        body = "<html>busy</html>";
        assertThat(gsi.codeAt(35.7, 139.7)).isEmpty();
        assertThat(queries).hasSize(1);

        status = 200;
        body = "{\"results\":{\"muniCd\":\"13118\",\"lv01Nm\":\"西日暮里二丁目\"}}";
        assertThat(gsi.codeAt(35.7281, 139.7707)).isEmpty();                   // resting: nothing sent
        assertThat(queries).hasSize(1);
        assertThat(counted).hasSize(1);

        now.addAndGet(GsiMunicipalities.PAUSE_MS);
        assertThat(gsi.codeAt(35.7281, 139.7707)).contains("13118");
        assertThat(queries).hasSize(2);
    }

    @Test
    void anAnswerThatIsNotJsonCountsAsAFailure() {
        body = "[1, 2]";
        assertThat(gsi.codeAt(35.7, 139.7)).isEmpty();
        body = "{\"results\":{\"muniCd\":\"13118\"}}";
        assertThat(gsi.codeAt(35.7281, 139.7707)).isEmpty();
        assertThat(queries).hasSize(1);                                         // resting after the odd answer
    }
}
