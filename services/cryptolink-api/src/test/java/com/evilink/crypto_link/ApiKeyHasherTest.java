package com.evilink.crypto_link.security;

import org.junit.jupiter.api.Test;

import java.util.HexFormat;

import static org.junit.jupiter.api.Assertions.*;

class ApiKeyHasherTest {

    @Test
    void shouldGenerateKnownSha256Hash() {

        byte[] hash = ApiKeyHasher.hash("abc");

        String actual = HexFormat.of()
                .formatHex(hash);

        String expected =
                "ba7816bf8f01cfea414140de5dae2223"
              + "b00361a396177a9cb410ff61f20015ad";

        assertEquals(expected, actual);
    }

    @Test
    void shouldGenerate32ByteHash() {

        byte[] hash =
                ApiKeyHasher.hash("cryptolink-test");

        assertEquals(32, hash.length);
    }

    @Test
    void shouldGenerateDeterministicHash() {

        byte[] first =
                ApiKeyHasher.hash("cryptolink-test");

        byte[] second =
                ApiKeyHasher.hash("cryptolink-test");

        assertArrayEquals(first, second);
    }

    @Test
    void shouldGenerateDifferentHashesForDifferentKeys() {

        byte[] first = ApiKeyHasher.hash("cl_test_1");
        byte[] second = ApiKeyHasher.hash("cl_test_2");

        assertFalse(
            MessageDigestEquals(first, second)
        );
    }

    @Test
    void shouldBeCaseSensitive() {

        byte[] first = ApiKeyHasher.hash("cl_test");
        byte[] second = ApiKeyHasher.hash("cl_TEST");

        assertFalse(
            MessageDigestEquals(first, second)
        );
    }

    @Test
    void shouldNotSilentlyNormalizeInput() {

        byte[] first = ApiKeyHasher.hash("cl_test");
        byte[] second = ApiKeyHasher.hash(" cl_test ");

        assertFalse(
            MessageDigestEquals(first, second)
        );
    }

    @Test
    void shouldRejectNullKey() {

        assertThrows(
            IllegalArgumentException.class,
            () -> ApiKeyHasher.hash(null)
        );
    }

    @Test
    void shouldRejectEmptyKey() {

        assertThrows(
            IllegalArgumentException.class,
            () -> ApiKeyHasher.hash("")
        );
    }

    @Test
    void shouldRejectBlankKey() {

        assertThrows(
            IllegalArgumentException.class,
            () -> ApiKeyHasher.hash("   ")
        );
    }

    private boolean MessageDigestEquals(
            byte[] first,
            byte[] second) {

        return java.security.MessageDigest.isEqual(
            first, second
        );
    }
}