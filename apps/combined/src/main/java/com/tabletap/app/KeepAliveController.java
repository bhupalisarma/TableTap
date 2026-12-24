package com.tabletap.app;

import java.util.List;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import com.tabletap.common.security.PublicEndpoints;

import io.swagger.v3.oas.annotations.Hidden;

/**
 * {@code GET /keepalive}: a two-byte answer for an external cron ping that keeps the hosted instance from
 * sleeping (DR-054). It touches no database and needs no token, so it is cheap and reveals nothing.
 */
@RestController
@Hidden
class KeepAliveController {

    static final String PATH = "/keepalive";

    @GetMapping(path = PATH, produces = MediaType.TEXT_PLAIN_VALUE)
    String keepAlive() {
        return "ok";
    }

    @Configuration(proxyBeanMethods = false)
    static class Access {

        @Bean
        PublicEndpoints keepAlivePublicEndpoint() {
            return () -> List.of(PATH);
        }
    }
}
