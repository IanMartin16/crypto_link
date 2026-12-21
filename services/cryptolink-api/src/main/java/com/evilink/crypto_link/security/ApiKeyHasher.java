package com.evilink.crypto_link.security;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

public final class ApiKeyHasher {

    private static final String ALGORITHM = "SHA-256";

    private ApiKeyHasher() {
    }

    public static byte[] hash(String apiKey) {

        if (apiKey == null || apiKey.isBlank()) {
            throw new IllegalArgumentException(
                "API key must not be empty"
            );
        }

        try {
            MessageDigest digest =
                MessageDigest.getInstance(ALGORITHM);

            return digest.digest(
                apiKey.getBytes(StandardCharsets.UTF_8)
            );

        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(
                "SHA-256 algorithm is unavailable", e
            );
        }
    }
}