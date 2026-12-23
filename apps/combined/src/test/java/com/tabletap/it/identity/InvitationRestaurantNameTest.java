package com.tabletap.it.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.tabletap.common.events.EventEnvelope;
import com.tabletap.common.events.catalog.RestaurantNamed;
import com.tabletap.common.persistence.outbox.OutboxRelay;
import com.tabletap.identity.internal.staff.RestaurantNames;
import com.tabletap.it.support.ApiTestBase;
import com.tabletap.it.support.MutableClock;
import com.tabletap.it.support.TestApi;

/** Invitation screens name the inviting restaurant, and only that one (DR-036). */
class InvitationRestaurantNameTest extends ApiTestBase {

    @Autowired
    MutableClock clock;

    @Autowired
    RestaurantNames names;

    @Autowired
    PlatformTransactionManager transactionManager;

    @Autowired
    OutboxRelay relay;

    @AfterEach
    void resetClock() {
        clock.reset();
    }

    @Test
    void thePreviewNamesTheInvitingRestaurant() {
        Staff owner = signUpOwner("Café Aroma");
        String token = invite(owner, uniqueEmail("cook"));

        TestApi.Response preview = preview(token);

        assertThat(preview.status()).isEqualTo(200);
        assertThat(preview.text("restaurantName")).isEqualTo("Café Aroma");
        assertThat(preview.text("role")).isEqualTo("KITCHEN");
    }

    @Test
    void aRenameReachesThePreview() {
        Staff owner = signUpOwner("Old Name");
        String token = invite(owner, uniqueEmail("cook"));
        await().atMost(Duration.ofSeconds(10)).until(() -> api.get("/api/v1/restaurant", owner.accessToken())
                .status() == 200);

        assertThat(api.put("/api/v1/restaurant", Map.of("name", "New Name"), owner.accessToken()).status())
                .isEqualTo(200);

        await().atMost(Duration.ofSeconds(10))
                .until(() -> "New Name".equals(preview(token).text("restaurantName")));
    }

    @Test
    void anExpiredInviteNamesTheRestaurantOnPreviewAndAccept() {
        Staff owner = signUpOwner("Café Aroma");
        String token = invite(owner, uniqueEmail("cook"));
        clock.advance(Duration.ofHours(73));

        TestApi.Response preview = preview(token);
        TestApi.Response accept = api.post("/api/v1/auth/invitations/accept",
                Map.of("token", token, "password", PASSWORD, "displayName", "Ravi"), null);

        for (TestApi.Response response : new TestApi.Response[] {preview, accept}) {
            assertThat(response.status()).isEqualTo(410);
            assertThat(response.error()).isEqualTo("INVITATION_EXPIRED");
            assertThat(response.body().get("details").get("restaurantName").asString()).isEqualTo("Café Aroma");
        }
    }

    @Test
    void emailTakenNamesTheInvitingRestaurantAndNeverTheOther() {
        Staff elsewhere = signUpOwner("Secret Bistro");
        Staff taken = inviteAndAccept(elsewhere, "WAITER");
        Staff owner = signUpOwner("Café Aroma");
        String token = invite(owner, taken.email());

        TestApi.Response accept = api.post("/api/v1/auth/invitations/accept",
                Map.of("token", token, "password", PASSWORD, "displayName", "Ravi"), null);

        assertThat(accept.status()).isEqualTo(409);
        assertThat(accept.error()).isEqualTo("EMAIL_TAKEN");
        assertThat(accept.body().get("details").get("restaurantName").asString()).isEqualTo("Café Aroma");
        assertThat(accept.body().toString()).doesNotContain("Secret Bistro");
        assertThat(preview(token).body().toString()).as("nor the preview").doesNotContain("Secret Bistro");
    }

    @Test
    void anOlderNameNeverReplacesANewerOne() {
        Staff owner = signUpOwner("First");
        UUID restaurant = owner.restaurantId().value();

        names.handle(EventEnvelope.of(owner.restaurantId(), new RestaurantNamed("Third", 5), Clock.systemUTC()));
        names.handle(EventEnvelope.of(owner.restaurantId(), new RestaurantNamed("Second", 3), Clock.systemUTC()));

        assertThat(names.find(restaurant)).hasValue("Third");
        assertThat(names.find(UUID.randomUUID())).as("an unknown restaurant has no name").isEmpty();
    }

    @Test
    void restaurantsThatExistedBeforeTheEventAreAnnouncedByTheMigration() throws Exception {
        Staff owner = signUpOwner("Café Aroma");
        await().atMost(Duration.ofSeconds(10)).until(() -> api.get("/api/v1/restaurant", owner.accessToken())
                .status() == 200);
        // As if the restaurant predated identity's copy.
        jdbc.update("delete from identity.restaurant_names where restaurant_id = ?", owner.restaurantId().value());

        String sql = new String(new ClassPathResource("db/migration/catalog/V5__announce_restaurant_names.sql")
                .getContentAsByteArray(), StandardCharsets.UTF_8);
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            jdbc.execute("set local search_path to catalog");
            jdbc.execute(sql);
        });
        relay.wakeUp();

        await().atMost(Duration.ofSeconds(10)).until(() -> names.find(owner.restaurantId().value())
                .filter("Café Aroma"::equals).isPresent());
    }

    private Staff signUpOwner(String restaurantName) {
        String email = uniqueEmail("owner");
        TestApi.Response signup = api.post("/api/v1/auth/signup", Map.of("email", email, "password", PASSWORD,
                "displayName", "Asha", "restaurantName", restaurantName), null);
        assertThat(signup.status()).as(signup.body().toString()).isEqualTo(201);
        return toStaff(email, signup);
    }

    private String invite(Staff owner, String email) {
        int before = emails.to(email).size();
        assertThat(api.post("/api/v1/staff/invitations", Map.of("email", email, "role", "KITCHEN"),
                owner.accessToken()).status()).isEqualTo(201);
        return emails.awaitInvitationToken(email, before + 1);
    }

    private TestApi.Response preview(String token) {
        return api.post("/api/v1/auth/invitations/preview", Map.of("token", token), null);
    }
}
