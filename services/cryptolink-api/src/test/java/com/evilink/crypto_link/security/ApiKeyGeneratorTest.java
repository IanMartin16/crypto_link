package com.evilink.crypto_link.security;

import org.junit.jupiter.api.Test;

import java.util.HashSet;

import static org.junit.jupiter.api.Assertions.*;

class ApiKeyGeneratorTest {

    @Test
    void shouldPreserveExistingKeyFormat() {

        String key = ApiKeyGenerator.generate();

        assertEquals(35, key.length());

        assertTrue(
                key.matches("cl_[A-Za-z0-9_-]{32}")
        );
    }

    @Test
    void shouldGenerateDifferentCredentials() {

        var keys = new HashSet<String>();

        for (int i = 0; i < 1000; i++) {

            assertTrue(
                    keys.add(ApiKeyGenerator.generate())
            );
        }

        assertEquals(1000, keys.size());
    }

    @Test
    void shouldGenerateHashCompatibleCredential() {

        String key = ApiKeyGenerator.generate();

        assertEquals(
                32,
                ApiKeyHasher.hash(key).length
        );
    }
}