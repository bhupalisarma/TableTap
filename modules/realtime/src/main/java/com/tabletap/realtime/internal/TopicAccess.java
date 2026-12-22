package com.tabletap.realtime.internal;

import java.util.Optional;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.tabletap.common.security.AuthenticatedUser;
import com.tabletap.common.security.Role;

/**
 * Who may subscribe to which topic. Every topic belongs to one restaurant, and only that restaurant's
 * people may listen:
 * <ul>
 * <li>{@code /topic/restaurants/{r}/kitchen}: kitchen and owner</li>
 * <li>{@code /topic/restaurants/{r}/waiters}: waiters and owner</li>
 * <li>{@code /topic/restaurants/{r}/tables/{t}}: the diners of table t, waiters and owner</li>
 * <li>{@code /topic/restaurants/{r}/menu}: everyone at the restaurant</li>
 * </ul>
 * Anything else is refused.
 */
final class TopicAccess {

    enum Kind { KITCHEN, WAITERS, TABLE, MENU }

    record Topic(Kind kind, UUID restaurantId, UUID tableId) {
    }

    private static final Pattern TOPIC = Pattern.compile(
            "^/topic/restaurants/([0-9a-f-]{36})/(kitchen|waiters|menu|tables/([0-9a-f-]{36}))$");

    private TopicAccess() {
    }

    static Optional<Topic> parse(String destination) {
        if (destination == null) {
            return Optional.empty();
        }
        Matcher m = TOPIC.matcher(destination);
        if (!m.matches()) {
            return Optional.empty();
        }
        try {
            UUID restaurant = UUID.fromString(m.group(1));
            return Optional.of(switch (m.group(2)) {
                case "kitchen" -> new Topic(Kind.KITCHEN, restaurant, null);
                case "waiters" -> new Topic(Kind.WAITERS, restaurant, null);
                case "menu" -> new Topic(Kind.MENU, restaurant, null);
                default -> new Topic(Kind.TABLE, restaurant, UUID.fromString(m.group(3)));
            });
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    /** Role and tenant check only; the caller also checks a diner's table is still theirs (QR generation). */
    static boolean allowed(AuthenticatedUser user, Topic topic) {
        if (!user.restaurantId().value().equals(topic.restaurantId())) {
            return false;
        }
        Role role = user.role();
        return switch (topic.kind()) {
            case KITCHEN -> role == Role.KITCHEN || role == Role.OWNER;
            case WAITERS -> role == Role.WAITER || role == Role.OWNER;
            case MENU -> true;
            case TABLE -> role == Role.WAITER || role == Role.OWNER
                    || role == Role.DINER && user.tableId().map(topic.tableId()::equals).orElse(false);
        };
    }
}
