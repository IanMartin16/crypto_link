package com.evilink.crypto_link.security;

import java.security.SecureRandom;
import java.util.Base64;

public final class ApiKeyGenerator {

    private static final SecureRandom RANDOM =
            new SecureRandom();

    private static final int KEY_BYTES = 24;

    private static final String PREFIX = "cl_";

    private ApiKeyGenerator() {
    }

    public static String generate() {

        byte[] bytes = new byte[KEY_BYTES];

        RANDOM.nextBytes(bytes);

        return PREFIX + Base64.getUrlEncoder()
                .withoutPadding()
                .encodeToString(bytes);
    }
}