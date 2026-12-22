package com.tabletap.it.catalog;

import static org.assertj.core.api.Assertions.assertThat;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.net.http.HttpResponse;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import javax.imageio.ImageIO;

import org.junit.jupiter.api.Test;

import com.google.zxing.BinaryBitmap;
import com.google.zxing.RGBLuminanceSource;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.qrcode.QRCodeReader;
import com.tabletap.it.support.ApiTestBase;
import com.tabletap.it.support.TestApi;

class TablesTest extends ApiTestBase {

    @Test
    void theRestaurantExistsSoonAfterSignUp() {
        Staff owner = signUpOwner(); // waits for RESTAURANT_NOT_READY to clear

        TestApi.Response restaurant = api.get("/api/v1/restaurant", owner.accessToken());

        assertThat(restaurant.text("id")).isEqualTo(owner.restaurantId().toString());
        assertThat(restaurant.text("name")).isEqualTo("Spice Route");
    }

    @Test
    void ownerAddsTablesWithUnguessableTokensAndQrUrls() {
        Staff owner = signUpOwner();
        Set<String> tokens = new HashSet<>();
        for (int i = 1; i <= 5; i++) {
            TestApi.Response created = api.post("/api/v1/tables", Map.of("label", "T" + i), owner.accessToken());
            assertThat(created.status()).isEqualTo(201);
            assertThat(created.text("qrToken")).matches("t_[A-Za-z0-9_-]{22}");
            assertThat(created.text("qrUrl")).isEqualTo("http://localhost:5173/t/" + created.text("qrToken"));
            tokens.add(created.text("qrToken"));
        }
        assertThat(tokens).hasSize(5);
    }

    @Test
    void labelsAreUniquePerRestaurantIgnoringCase() {
        Staff owner = signUpOwner();
        createTable(owner, "Patio 1");

        TestApi.Response duplicate = api.post("/api/v1/tables", Map.of("label", " patio 1 "), owner.accessToken());
        assertThat(duplicate.status()).isEqualTo(409);
        assertThat(duplicate.error()).isEqualTo("TABLE_LABEL_TAKEN");

        // Another restaurant may use the same label.
        assertThat(api.post("/api/v1/tables", Map.of("label", "Patio 1"), signUpOwner().accessToken()).status())
                .isEqualTo(201);
    }

    @Test
    void aRemovedTablesLabelCanBeReused() {
        Staff owner = signUpOwner();
        Table old = createTable(owner, "T1");
        api.delete("/api/v1/tables/" + old.id(), owner.accessToken());

        assertThat(api.post("/api/v1/tables", Map.of("label", "T1"), owner.accessToken()).status()).isEqualTo(201);
    }

    @Test
    void rotationReplacesTheTokenAndTheQrCode() {
        Staff owner = signUpOwner();
        Table table = createTable(owner, "T1");

        TestApi.Response rotated = api.post("/api/v1/tables/" + table.id() + "/rotate-token", Map.of(),
                owner.accessToken());

        assertThat(rotated.text("qrToken")).isNotEqualTo(table.token()).matches("t_[A-Za-z0-9_-]{22}");
        assertThat(api.get("/api/v1/public/tables/" + table.token(), null).status()).isEqualTo(404);
        assertThat(decodeQr(owner, table)).endsWith("/t/" + rotated.text("qrToken"));
    }

    @Test
    void qrPngEncodesTheTableUrl() throws Exception {
        Staff owner = signUpOwner();
        Table table = createTable(owner, "T3");

        HttpResponse<byte[]> png = api.getBytes("/api/v1/tables/" + table.id() + "/qr.png?size=256", owner.accessToken());

        assertThat(png.statusCode()).isEqualTo(200);
        assertThat(png.headers().firstValue("Content-Type")).hasValue("image/png");
        assertThat(png.headers().firstValue("Cache-Control")).hasValueSatisfying(v -> assertThat(v).contains("no-store"));
        BufferedImage image = ImageIO.read(new ByteArrayInputStream(png.body()));
        assertThat(image.getWidth()).isEqualTo(256);
        assertThat(decodeQr(owner, table)).isEqualTo("http://localhost:5173/t/" + table.token());
        assertThat(api.get("/api/v1/tables/" + table.id() + "/qr.png?size=5000", owner.accessToken()).status())
                .isEqualTo(400);
    }

    @Test
    void theQrLandingPageCanGreetTheDinerBeforeSignIn() {
        Staff owner = signUpOwner();
        Table table = createTable(owner, "Window 2");

        TestApi.Response greeting = api.get("/api/v1/public/tables/" + table.token(), null);

        assertThat(greeting.status()).isEqualTo(200);
        assertThat(greeting.text("restaurantName")).isEqualTo("Spice Route");
        assertThat(greeting.text("tableLabel")).isEqualTo("Window 2");
        assertThat(api.get("/api/v1/public/tables/nonsense", null).error()).isEqualTo("TABLE_NOT_FOUND");
    }

    @Test
    void waitersAndKitchenSeeTablesButNotTheirTokens() {
        Staff owner = signUpOwner();
        Table table = createTable(owner, "T1");
        Staff waiter = inviteAndAccept(owner, "WAITER");

        TestApi.Response list = api.get("/api/v1/tables", waiter.accessToken());

        assertThat(list.status()).isEqualTo(200);
        assertThat(list.body().get("items").get(0).get("label").asString()).isEqualTo("T1");
        assertThat(list.body().toString()).doesNotContain(table.token()).doesNotContain("qrToken");
        assertThat(api.post("/api/v1/tables", Map.of("label", "T9"), waiter.accessToken()).status()).isEqualTo(403);
        assertThat(api.getBytes("/api/v1/tables/" + table.id() + "/qr.png", waiter.accessToken()).statusCode())
                .isEqualTo(403);
        assertThat(api.post("/api/v1/tables/" + table.id() + "/rotate-token", Map.of(), waiter.accessToken()).status())
                .isEqualTo(403);
    }

    @Test
    void labelsAreValidated() {
        Staff owner = signUpOwner();

        assertThat(api.post("/api/v1/tables", Map.of("label", " "), owner.accessToken()).error())
                .isEqualTo("VALIDATION_FAILED");
        assertThat(api.post("/api/v1/tables", Map.of("label", "x".repeat(41)), owner.accessToken()).error())
                .isEqualTo("VALIDATION_FAILED");
    }

    private String decodeQr(Staff owner, Table table) {
        try {
            byte[] png = api.getBytes("/api/v1/tables/" + table.id() + "/qr.png", owner.accessToken()).body();
            BufferedImage image = ImageIO.read(new ByteArrayInputStream(png));
            int[] pixels = image.getRGB(0, 0, image.getWidth(), image.getHeight(), null, 0, image.getWidth());
            var source = new RGBLuminanceSource(image.getWidth(), image.getHeight(), pixels);
            return new QRCodeReader().decode(new BinaryBitmap(new HybridBinarizer(source))).getText();
        } catch (Exception e) {
            throw new AssertionError("QR code did not decode", e);
        }
    }
}
