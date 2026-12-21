package com.evilink.crypto_link.security;

import com.evilink.crypto_link.persistence
        .ApiKeyRepository.CredentialConsumerRow;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class ConsumerContextServiceTest {

    private static final Instant NOW =
            Instant.parse("2026-12-10T12:00:00Z");

    private static final UUID CONSUMER_ID =
            UUID.randomUUID();

    private static final UUID CREDENTIAL_ID =
            UUID.randomUUID();

    @Test
    void shouldResolveActiveExternalConsumer() {

        var row = row(
                "ACTIVE", "ACTIVE", "EXTERNAL",
                "PRO", "PRO", null, null
        );

        var context = ConsumerContextService
                .evaluate(row, NOW)
                .orElseThrow();

        assertEquals(CONSUMER_ID, context.consumerId());
        assertEquals(CREDENTIAL_ID, context.credentialId());
        assertEquals(ApiKeyStore.Plan.PRO, context.plan());
        assertTrue(context.isExternal());
    }

    @Test
    void shouldRejectRevokedCredential() {

        var row = row(
                "REVOKED", "ACTIVE", "EXTERNAL",
                "PRO", "PRO", null, null
        );

        assertTrue(
                ConsumerContextService
                        .evaluate(row, NOW).isEmpty()
        );
    }

    @Test
    void shouldRejectDisabledCredential() {

        var row = row(
                "DISABLED", "ACTIVE", "EXTERNAL",
                "PRO", "PRO", null, null
        );

        assertTrue(
                ConsumerContextService
                        .evaluate(row, NOW).isEmpty()
        );
    }

    @Test
    void shouldRejectCredentialWithRevocationTimestamp() {

        var row = row(
                "ACTIVE", "ACTIVE", "EXTERNAL",
                "PRO", "PRO", null, timestamp(NOW)
        );

        assertTrue(
                ConsumerContextService
                        .evaluate(row, NOW).isEmpty()
        );
    }

    @Test
    void shouldRejectExpiredCredential() {

        var row = row(
                "ACTIVE", "ACTIVE", "EXTERNAL",
                "PRO", "PRO",
                timestamp(NOW.minusSeconds(1)), null
        );

        assertTrue(
                ConsumerContextService
                        .evaluate(row, NOW).isEmpty()
        );
    }

    @Test
    void shouldRejectCredentialAtExactExpiration() {

        var row = row(
                "ACTIVE", "ACTIVE", "EXTERNAL",
                "PRO", "PRO", timestamp(NOW), null
        );

        assertTrue(
                ConsumerContextService
                        .evaluate(row, NOW).isEmpty()
        );
    }

    @Test
    void shouldAcceptCredentialBeforeExpiration() {

        var row = row(
                "ACTIVE", "ACTIVE", "EXTERNAL",
                "FREE", "FREE",
                timestamp(NOW.plusSeconds(60)), null
        );

        assertTrue(
                ConsumerContextService
                        .evaluate(row, NOW).isPresent()
        );
    }

    @Test
    void shouldRejectSuspendedConsumer() {

        var row = row(
                "ACTIVE", "SUSPENDED", "EXTERNAL",
                "PRO", "PRO", null, null
        );

        assertTrue(
                ConsumerContextService
                        .evaluate(row, NOW).isEmpty()
        );
    }

    @Test
    void shouldRejectPendingReviewConsumer() {

        var row = row(
                "ACTIVE", "PENDING_REVIEW", "UNCLASSIFIED",
                "BUSINESS", "BUSINESS", null, null
        );

        assertTrue(
                ConsumerContextService
                        .evaluate(row, NOW).isEmpty()
        );
    }

    @Test
    void shouldRejectUnclassifiedConsumer() {

        var row = row(
                "ACTIVE", "ACTIVE", "UNCLASSIFIED",
                "FREE", "FREE", null, null
        );

        assertTrue(
                ConsumerContextService
                        .evaluate(row, NOW).isEmpty()
        );
    }

    @Test
    void shouldRejectExternalConsumerWithoutPlan() {

        var row = row(
                "ACTIVE", "ACTIVE", "EXTERNAL",
                "PRO", null, null, null
        );

        assertTrue(
                ConsumerContextService
                        .evaluate(row, NOW).isEmpty()
        );
    }

    @Test
    void shouldRejectUnknownPlan() {

        var row = row(
                "ACTIVE", "ACTIVE", "EXTERNAL",
                "DEVELOPER", "DEVELOPER", null, null
        );

        assertTrue(
                ConsumerContextService
                        .evaluate(row, NOW).isEmpty()
        );
    }

    @Test
    void shouldRejectPlanMismatch() {

        var row = row(
                "ACTIVE", "ACTIVE", "EXTERNAL",
                "FREE", "PRO", null, null
        );

        assertTrue(
                ConsumerContextService
                        .evaluate(row, NOW).isEmpty()
        );
    }

    @Test
    void shouldResolveInternalConsumerWithoutCommercialPlan() {

        var row = row(
                "ACTIVE", "ACTIVE", "INTERNAL",
                "PRO", null, null, null
        );

        var context = ConsumerContextService
                .evaluate(row, NOW)
                .orElseThrow();

        assertTrue(context.isInternal());
        assertNull(context.plan());
    }

    @Test
    void shouldRejectUnknownConsumerType() {

        var row = row(
                "ACTIVE", "ACTIVE", "UNKNOWN",
                "PRO", "PRO", null, null
        );

        assertTrue(
                ConsumerContextService
                        .evaluate(row, NOW).isEmpty()
        );
    }

    private CredentialConsumerRow row(
            String credentialStatus,
            String consumerStatus,
            String consumerType,
            String credentialPlan,
            String consumerPlan,
            OffsetDateTime expiresAt,
            OffsetDateTime revokedAt) {

        return new CredentialConsumerRow(
                CREDENTIAL_ID,
                CONSUMER_ID,
                credentialPlan,
                credentialStatus,
                expiresAt,
                revokedAt,
                consumerType,
                consumerPlan,
                consumerStatus
        );
    }

    private OffsetDateTime timestamp(Instant instant) {

        return instant.atOffset(ZoneOffset.UTC);
    }
}