package com.tabletap.common.security;

/** Every role a caller can have. Spring authorities are {@code ROLE_<name>}. */
public enum Role {
    OWNER,
    KITCHEN,
    WAITER,
    DINER;

    public boolean isStaff() {
        return this != DINER;
    }
}
