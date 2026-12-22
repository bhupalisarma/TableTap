package com.tabletap.common.web;

import jakarta.servlet.http.HttpServletRequest;

/**
 * The caller's IP address, used as a rate-limit key. Behind a proxy (Render) the {@code prod} profile
 * sets {@code server.forward-headers-strategy=native}, so Tomcat resolves this from trusted
 * {@code X-Forwarded-For} headers; clients cannot spoof it directly.
 */
public final class ClientIp {

    private ClientIp() {
    }

    public static String of(HttpServletRequest request) {
        return request.getRemoteAddr();
    }
}
