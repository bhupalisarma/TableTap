package com.tabletap.it.observability;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.web.server.LocalServerPort;

import com.tabletap.it.support.ApiTestBase;

/** The cron keep-alive answer is tiny, public and uncached (DR-054). */
class KeepAliveTest extends ApiTestBase {

    @LocalServerPort
    int port;

    @Test
    void answersTwoBytesWithoutAToken() throws Exception {
        HttpResponse<byte[]> response = HttpClient.newHttpClient().send(
                HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/keepalive")).GET().build(),
                HttpResponse.BodyHandlers.ofByteArray());

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(new String(response.body())).isEqualTo("ok");
        assertThat(response.headers().firstValue("Content-Type")).hasValueSatisfying(t -> assertThat(t).startsWith("text/plain"));
        assertThat(response.headers().firstValue("Cache-Control")).hasValueSatisfying(c -> assertThat(c).contains("no-store"));
    }

    @Test
    void apiResponsesAreNeverCacheableSoAProxyCannotStoreThem() {
        Staff owner = signUpOwner();
        assertThat(api.get("/api/v1/staff/me", owner.accessToken()).headers().firstValue("Cache-Control"))
                .hasValueSatisfying(c -> assertThat(c).contains("no-store"));
        assertThat(api.post("/api/v1/auth/login", java.util.Map.of("email", owner.email(), "password", PASSWORD), null)
                .headers().firstValue("Cache-Control")).hasValueSatisfying(c -> assertThat(c).contains("no-store"));
    }
}
