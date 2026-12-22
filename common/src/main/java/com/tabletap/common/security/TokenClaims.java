package com.tabletap.common.security;

/** Claim names in TableTap access tokens. Shared by the issuer (identity) and every verifier. */
public final class TokenClaims {

    /** Restaurant (tenant) the token acts for. */
    public static final String RESTAURANT_ID = "rid";
    /** Roles, without the {@code ROLE_} prefix. */
    public static final String ROLES = "roles";
    /** {@code staff} or {@code diner}. */
    public static final String KIND = "kind";
    /** Diner tokens only: the table the diner verified at. */
    public static final String TABLE_ID = "tid";

    /**
     * Diner tokens only: the generation of the table's QR token the diner signed in with. Rotating the QR
     * token increments the generation, which revokes every diner token issued before.
     */
    public static final String TABLE_GENERATION = "tgen";

    public static final String KIND_STAFF = "staff";
    public static final String KIND_DINER = "diner";

    /** Every access token is issued for this audience; verifiers reject any other. */
    public static final String AUDIENCE = "tabletap-api";

    private TokenClaims() {
    }
}
