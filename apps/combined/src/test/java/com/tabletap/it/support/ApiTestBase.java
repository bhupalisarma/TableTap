package com.tabletap.it.support;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;

import com.tabletap.common.tenant.RestaurantId;

import tools.jackson.databind.json.JsonMapper;

/** Base for HTTP integration tests, with helpers that create owners, staff and diners through the API. */
@AppIntegrationTest
public abstract class ApiTestBase {

    protected static final String PASSWORD = "correct-horse-battery";

    @LocalServerPort
    protected int port;

    @Autowired
    protected JsonMapper json;

    @Autowired
    protected RecordingEmailSender emails;

    @Autowired
    protected JdbcTemplate jdbc;

    protected TestApi api;

    /** A table as its owner sees it. */
    public record Table(UUID id, String label, String token) {
    }

    /** A signed-in staff member. */
    public record Staff(String email, UUID userId, RestaurantId restaurantId, String accessToken, String refreshToken) {
    }

    @BeforeEach
    void setUpApi() {
        api = new TestApi(port, json);
    }

    protected static String uniqueEmail(String prefix) {
        return prefix + "-" + UUID.randomUUID().toString().substring(0, 8) + "@example.com";
    }

    protected Staff signUpOwner() {
        String email = uniqueEmail("owner");
        TestApi.Response response = api.post("/api/v1/auth/signup", Map.of("email", email, "password", PASSWORD,
                "displayName", "Asha Owner", "restaurantName", "Spice Route"), null);
        assertThat(response.status()).as(response.body().toString()).isEqualTo(201);
        Staff owner = toStaff(email, response);
        awaitRestaurantReady(owner);
        return owner;
    }

    /**
     * The catalog creates the restaurant from identity's RestaurantRegistered event, so for a moment
     * after sign-up its endpoints answer RESTAURANT_NOT_READY. Clients retry; so do tests.
     */
    protected void awaitRestaurantReady(Staff owner) {
        await().atMost(Duration.ofSeconds(10)).pollInterval(Duration.ofMillis(20))
                .until(() -> api.get("/api/v1/restaurant", owner.accessToken()).status() == 200);
    }

    /**
     * Ordering and realtime check a diner's QR generation against a local copy kept from catalog's
     * TableTokenRotated events, so a rotation or removal takes effect once that event has been processed
     * by both (outbox relay, then the event bus). Waits for that.
     */
    protected void awaitTableChangeProcessed(UUID tableId, long atLeastGeneration, boolean removed) {
        await().atMost(Duration.ofSeconds(10)).pollInterval(Duration.ofMillis(20)).until(() -> {
            for (String schema : List.of("ordering", "realtime")) {
                Integer seen = jdbc.queryForObject("select count(*) from " + schema + ".table_token_generations "
                        + "where table_id = ? and token_generation >= ? and (removed or not ?)",
                        Integer.class, tableId, atLeastGeneration, removed);
                if (seen == null || seen == 0) {
                    return false;
                }
            }
            return true;
        });
    }

    protected Table createTable(Staff owner, String label) {
        TestApi.Response created = api.post("/api/v1/tables", Map.of("label", label), owner.accessToken());
        assertThat(created.status()).as(created.body().toString()).isEqualTo(201);
        return new Table(UUID.fromString(created.text("id")), label, created.text("qrToken"));
    }

    protected UUID createCategory(Staff owner, String name) {
        TestApi.Response created = api.post("/api/v1/menu/categories", Map.of("name", name), owner.accessToken());
        assertThat(created.status()).as(created.body().toString()).isEqualTo(201);
        return UUID.fromString(created.text("id"));
    }

    /** @param stock null for an item whose stock is not tracked */
    protected UUID createItem(Staff owner, UUID categoryId, String name, long pricePaise, Integer stock) {
        Map<String, Object> body = new java.util.HashMap<>(Map.of("categoryId", categoryId.toString(), "name", name,
                "pricePaise", pricePaise));
        if (stock != null) {
            body.put("stock", stock);
        }
        TestApi.Response created = api.post("/api/v1/menu/items", body, owner.accessToken());
        assertThat(created.status()).as(created.body().toString()).isEqualTo(201);
        return UUID.fromString(created.text("id"));
    }

    /** Invites, reads the emailed link, accepts: the full path a real staff member takes. */
    protected Staff inviteAndAccept(Staff owner, String role) {
        String email = uniqueEmail(role.toLowerCase());
        TestApi.Response invited = api.post("/api/v1/staff/invitations", Map.of("email", email, "role", role),
                owner.accessToken());
        assertThat(invited.status()).as(invited.body().toString()).isEqualTo(201);
        String token = emails.awaitInvitationToken(email, 1);
        TestApi.Response accepted = api.post("/api/v1/auth/invitations/accept",
                Map.of("token", token, "password", PASSWORD, "displayName", "Ravi " + role), null);
        assertThat(accepted.status()).as(accepted.body().toString()).isEqualTo(201);
        return toStaff(email, accepted);
    }

    /** Requests and verifies a code; returns the diner access token. */
    protected String signInDiner(String tableToken, String email) {
        int before = emails.to(email).size();
        assertThat(api.post("/api/v1/diner/otp", Map.of("tableToken", tableToken, "email", email), null).status())
                .isEqualTo(202);
        String code = emails.awaitOtpCode(email, before + 1);
        TestApi.Response verified = api.post("/api/v1/diner/otp/verify",
                Map.of("tableToken", tableToken, "email", email, "code", code), null);
        assertThat(verified.status()).as(verified.body().toString()).isEqualTo(200);
        return verified.text("accessToken");
    }

    /** Signs a new diner in at the table and joins its session; returns the diner's token. */
    protected String seatDiner(Table table) {
        String token = signInDiner(table.token(), uniqueEmail("diner"));
        TestApi.Response joined = api.post("/api/v1/diner/session", Map.of(), token);
        assertThat(joined.status()).as(joined.body().toString()).isEqualTo(200);
        return token;
    }

    protected static Map<String, Object> line(UUID itemId, int quantity) {
        return Map.of("itemId", itemId.toString(), "quantity", quantity);
    }

    protected TestApi.Response placeOrder(String dinerToken, String idempotencyKey, List<Map<String, Object>> lines) {
        return api.post("/api/v1/diner/orders", Map.of("lines", lines), dinerToken,
                idempotencyKey == null ? Map.of() : Map.of("Idempotency-Key", idempotencyKey));
    }

    protected static String newKey() {
        return "key-" + UUID.randomUUID();
    }

    protected TestApi.Response moveOrder(Staff staff, String orderId, String status) {
        return api.post("/api/v1/orders/" + orderId + "/status", Map.of("status", status), staff.accessToken());
    }

    protected Staff toStaff(String email, TestApi.Response session) {
        var user = session.body().get("user");
        return new Staff(email, UUID.fromString(user.get("id").asString()),
                RestaurantId.of(UUID.fromString(user.get("restaurantId").asString())),
                session.text("accessToken"), refreshCookie(session));
    }

    /** The refresh-token cookie's name, and the header refresh and logout require (DR-051). */
    protected static final String REFRESH_COOKIE = "tabletap_refresh";
    protected static final Map<String, String> CSRF_HEADER = Map.of("X-Requested-With", "XMLHttpRequest");

    /** The refresh-token cookie's full Set-Cookie header in a response, or null. */
    protected static String refreshSetCookie(TestApi.Response response) {
        return response.headers().allValues("Set-Cookie").stream()
                .filter(c -> c.startsWith(REFRESH_COOKIE + "=")).findFirst().orElse(null);
    }

    /** The refresh token a response set in its cookie, or null. */
    protected static String refreshCookie(TestApi.Response response) {
        String header = refreshSetCookie(response);
        if (header == null) {
            return null;
        }
        String value = header.substring(REFRESH_COOKIE.length() + 1, header.indexOf(';'));
        return value.isEmpty() ? null : value;
    }

    /** POSTs to refresh as the browser does: the token in the cookie, plus the CSRF header. */
    protected TestApi.Response refresh(String refreshToken) {
        return refresh(refreshToken, Map.of());
    }

    protected TestApi.Response refresh(String refreshToken, Map<String, String> extraHeaders) {
        Map<String, String> headers = new java.util.HashMap<>(CSRF_HEADER);
        headers.put("Cookie", REFRESH_COOKIE + "=" + refreshToken);
        headers.putAll(extraHeaders);
        return api.post("/api/v1/auth/refresh", Map.of(), null, headers);
    }

    protected TestApi.Response logout(String refreshToken) {
        return api.post("/api/v1/auth/logout", Map.of(), null,
                Map.of("X-Requested-With", "XMLHttpRequest", "Cookie", REFRESH_COOKIE + "=" + refreshToken));
    }
}
