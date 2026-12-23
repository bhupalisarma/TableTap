package com.tabletap.gateway;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.NoSuchAlgorithmException;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpServer;

/** Stand-ins for the services behind the gateway: each records what reaches it. Identity also serves a JWKS. */
final class StubServices {

    record Received(String service, String path, Map<String, List<String>> headers) {
    }

    static final Queue<Received> RECEIVED = new ConcurrentLinkedQueue<>();
    static final Map<String, HttpServer> SERVERS = new ConcurrentHashMap<>();
    static final RSAKey KEY;
    static final RSAKey OTHER_KEY;

    static {
        KEY = rsa("test-key");
        OTHER_KEY = rsa("attacker-key");
        for (String service : List.of("identity", "catalog", "ordering")) {
            start(service);
        }
    }

    private StubServices() {
    }

    static String url(String service) {
        return "http://127.0.0.1:" + SERVERS.get(service).getAddress().getPort();
    }

    private static void start(String service) {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/", exchange -> {
                String path = exchange.getRequestURI().getPath();
                byte[] body;
                if (service.equals("identity") && path.equals("/.well-known/jwks.json")) {
                    body = new JWKSet(KEY.toPublicJWK()).toString().getBytes(StandardCharsets.UTF_8);
                } else {
                    RECEIVED.add(new Received(service, path, Map.copyOf(exchange.getRequestHeaders())));
                    body = ("{\"service\":\"" + service + "\"}").getBytes(StandardCharsets.UTF_8);
                }
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
                exchange.close();
            });
            server.start();
            SERVERS.put(service, server);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    static String token(RSAKey key, String issuer, String audience, Instant expires) {
        try {
            SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(key.getKeyID()).build(),
                    new JWTClaimsSet.Builder().subject("user-1").issuer(issuer).audience(audience)
                            .issueTime(Date.from(Instant.now())).expirationTime(Date.from(expires)).build());
            jwt.sign(new RSASSASigner(key));
            return jwt.serialize();
        } catch (JOSEException e) {
            throw new IllegalStateException(e);
        }
    }

    private static RSAKey rsa(String keyId) {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            KeyPair pair = generator.generateKeyPair();
            return new RSAKey.Builder((RSAPublicKey) pair.getPublic()).privateKey((RSAPrivateKey) pair.getPrivate())
                    .keyID(keyId).build();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
