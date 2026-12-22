package com.tabletap.identity.internal.web;

import java.util.Map;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

/** Public keys for verifying access tokens. Other services fetch this in microservices mode. */
@RestController
@Tag(name = "Keys")
class JwksController {

    private final Map<String, Object> publicJwks;

    JwksController(RSAKey signingJwk) {
        this.publicJwks = new JWKSet(signingJwk.toPublicJWK()).toJSONObject(true);
    }

    @Operation(summary = "JSON Web Key Set (public keys only)")
    @GetMapping("/.well-known/jwks.json")
    Map<String, Object> jwks() {
        return publicJwks;
    }
}
