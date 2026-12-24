package com.tabletap.it.observability;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import com.tabletap.common.events.EventEnvelope;
import com.tabletap.common.events.ordering.OrderPlaced;
import com.tabletap.it.support.ApiTestBase;
import com.tabletap.it.support.RecordingEventHandler;
import com.tabletap.it.support.TestApi;

/** Events carry the trace of the request that caused them, and their handlers continue it (DR-050). */
@ExtendWith(OutputCaptureExtension.class)
class EventTracingTest extends ApiTestBase {

    @Autowired
    RecordingEventHandler<OrderPlaced> placedEvents;

    @Test
    void anEventsHandlerRunsInTheTraceOfTheRequestThatCausedIt() {
        Staff owner = signUpOwner();
        awaitRestaurantReady(owner);
        Table table = createTable(owner, "T1");
        UUID dal = createItem(owner, createCategory(owner, "Mains"), "Dal", 20_000, null);
        String diner = seatDiner(table);
        String traceId = newTraceId();

        TestApi.Response placed = api.post("/api/v1/diner/orders", Map.of("lines", List.of(line(dal, 1))), diner,
                Map.of("Idempotency-Key", newKey(), "traceparent", traceparent(traceId)));
        assertThat(placed.status()).as(placed.body().toString()).isEqualTo(201);
        String orderId = placed.text("id");

        EventEnvelope<OrderPlaced> event = await().atMost(Duration.ofSeconds(10)).until(
                () -> placedEvents.received().stream()
                        .filter(e -> e.payload().orderId().toString().equals(orderId)).findFirst().orElse(null),
                e -> e != null);
        // Written to the outbox with the request's trace, and handled in that same trace
        assertThat(event.traceparent()).startsWith("00-" + traceId + "-");
        assertThat(placedEvents.traceIdWhenHandled(event.eventId())).isEqualTo(traceId);
    }

    @Test
    void aRealHandlersLogLinesCarryTheTraceOfTheCausingRequest(CapturedOutput output) {
        Staff owner = signUpOwner();
        awaitRestaurantReady(owner);
        Staff kitchen = inviteAndAccept(owner, "KITCHEN");
        Table table = createTable(owner, "T1");
        UUID thali = createItem(owner, createCategory(owner, "Mains"), "Thali", 25_000, 5);
        String diner = seatDiner(table);
        String orderId = placeOrder(diner, newKey(), List.of(line(thali, 1))).text("id");
        String traceId = newTraceId();

        // The kitchen rejects the order; catalog's stock-release handler (OrderStatusChanged) logs what it did
        TestApi.Response rejected = api.post("/api/v1/orders/" + orderId + "/status",
                Map.of("status", "REJECTED", "reason", "Out of rice"), kitchen.accessToken(),
                Map.of("traceparent", traceparent(traceId)));
        assertThat(rejected.status()).as(rejected.body().toString()).isEqualTo(200);

        String line = await().atMost(Duration.ofSeconds(10)).until(() -> output.getOut().lines()
                .filter(l -> l.contains("Order " + orderId + " REJECTED: stock released"))
                .findFirst().orElse(null), l -> l != null);
        var log = json.readTree(line);
        assertThat(log.path("log").path("logger").asString()).endsWith("ReleaseStockOnVoidedOrder");
        assertThat(line).contains(traceId);
    }

    @Test
    void anEventFromARequestWithoutAnIncomingTraceStillCarriesThatRequestsOwnTrace() {
        Staff owner = signUpOwner();
        awaitRestaurantReady(owner);
        Table table = createTable(owner, "T1");
        UUID dal = createItem(owner, createCategory(owner, "Mains"), "Dal", 20_000, null);
        String diner = seatDiner(table);

        TestApi.Response placed = placeOrder(diner, newKey(), List.of(line(dal, 1)));
        String requestTrace = placed.headers().firstValue("X-Trace-Id").orElseThrow();
        String orderId = placed.text("id");

        EventEnvelope<OrderPlaced> event = await().atMost(Duration.ofSeconds(10)).until(
                () -> placedEvents.received().stream()
                        .filter(e -> e.payload().orderId().toString().equals(orderId)).findFirst().orElse(null),
                e -> e != null);
        assertThat(placedEvents.traceIdWhenHandled(event.eventId())).isEqualTo(requestTrace);
    }

    private static String newTraceId() {
        return UUID.randomUUID().toString().replace("-", "");
    }

    private static String traceparent(String traceId) {
        return "00-" + traceId + "-00f067aa0ba902b7-01";
    }
}
