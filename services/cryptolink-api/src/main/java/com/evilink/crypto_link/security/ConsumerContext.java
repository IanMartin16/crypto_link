package com.evilink.crypto_link.security;

import java.time.Instant;
import java.util.UUID;

public record ConsumerContext(

        UUID consumerId,
        UUID credentialId,
        ConsumerType consumerType,
        ApiKeyStore.Plan plan,
        Instant expiresAt

) {

    public boolean isInternal() {
        return consumerType == ConsumerType.INTERNAL;
    }

    public boolean isExternal() {
        return consumerType == ConsumerType.EXTERNAL;
    }

    public boolean isDevelopment() {
        return consumerType == ConsumerType.DEVELOPMENT;
    }
}