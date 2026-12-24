package com.evilink.crypto_link.security;

import com.evilink.crypto_link.persistence.ApiKeyRepository.CredentialConsumerRow;
import com.evilink.crypto_link.persistence.ApiKeyRepository;

import org.mockito.ArgumentCaptor;

import java.util.Optional;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class LegacyAccessResolverTest {

    private static final Instant NOW = Instant.parse("2026-12-23T12:00:00Z");

    private CredentialConsumerRow validRow(
            String consumerType,
            String consumerStatus) {

        CredentialConsumerRow row = mock(CredentialConsumerRow.class);

        when(row.consumerId()).thenReturn(UUID.randomUUID());
        when(row.credentialId()).thenReturn(UUID.randomUUID());
        when(row.consumerType()).thenReturn(consumerType);
        when(row.consumerStatus()).thenReturn(consumerStatus);
        when(row.consumerPlan()).thenReturn("PRO");
        when(row.credentialPlan()).thenReturn("PRO");
        when(row.credentialStatus()).thenReturn("ACTIVE");

        return row;
    }

    @Test
    void shouldAuthenticateActiveExternalConsumer() {

        var row = validRow("EXTERNAL", "ACTIVE");

        var access = ConsumerContextService
                .evaluateLegacyAccess(row, NOW)
                .orElseThrow();

        assertTrue(access.isIdentityBacked());
        assertEquals(ApiKeyStore.Plan.PRO, access.plan());
    }

    @Test
    void shouldAuthenticateInternalConsumer() {

        var row = validRow("INTERNAL", "ACTIVE");

        var access = ConsumerContextService
                .evaluateLegacyAccess(row, NOW)
                .orElseThrow();

        assertTrue(access.isIdentityBacked());
    }

    @Test
    void shouldAuthenticateDevelopmentConsumer() {

        var row = validRow("DEVELOPMENT", "ACTIVE");

        var access = ConsumerContextService
                .evaluateLegacyAccess(row, NOW)
                .orElseThrow();

        assertTrue(access.isIdentityBacked());
    }

    @Test
    void shouldPreservePendingLegacyAccess() {

        var row = validRow(
                "UNCLASSIFIED",
                "PENDING_REVIEW");

        var access = ConsumerContextService
                .evaluateLegacyAccess(row, NOW)
                .orElseThrow();

        assertFalse(access.isIdentityBacked());
        assertEquals(ApiKeyStore.Plan.PRO, access.plan());
    }

    @Test
    void shouldRejectSuspendedConsumer() {

        var row = validRow("EXTERNAL", "SUSPENDED");

        assertTrue(ConsumerContextService
                .evaluateLegacyAccess(row, NOW)
                .isEmpty());
    }

    @Test
    void shouldRejectDisabledConsumer() {

        var row = validRow("EXTERNAL", "DISABLED");

        assertTrue(ConsumerContextService
                .evaluateLegacyAccess(row, NOW)
                .isEmpty());
    }

    @Test
    void shouldRejectActiveUnclassifiedConsumer() {

        var row = validRow("UNCLASSIFIED", "ACTIVE");

        assertTrue(ConsumerContextService
                .evaluateLegacyAccess(row, NOW)
                .isEmpty());
    }

    @Test
    void shouldRejectPendingClassifiedConsumer() {

        var row = validRow(
                "EXTERNAL",
                "PENDING_REVIEW");

        assertTrue(ConsumerContextService
                .evaluateLegacyAccess(row, NOW)
                .isEmpty());
    }

    @Test
    void shouldRejectRevokedLegacyCredential() {

        var row = validRow(
                "UNCLASSIFIED",
                "PENDING_REVIEW");

        when(row.credentialStatus())
                .thenReturn("REVOKED");

        assertTrue(ConsumerContextService
                .evaluateLegacyAccess(row, NOW)
                .isEmpty());
    }

    @Test
    void shouldRejectExpiredLegacyCredential() {

        var row = validRow(
                "UNCLASSIFIED",
                "PENDING_REVIEW");

        when(row.expiresAt()).thenReturn(
                OffsetDateTime.ofInstant(
                        NOW,
                        ZoneOffset.UTC));

        assertTrue(ConsumerContextService
                .evaluateLegacyAccess(row, NOW)
                .isEmpty());
    }

    @Test
    void shouldRejectInconsistentPlans() {

        var row = validRow("EXTERNAL", "ACTIVE");

        when(row.credentialPlan())
                .thenReturn("FREE");

        assertTrue(ConsumerContextService
                .evaluateLegacyAccess(row, NOW)
                .isEmpty());
    }

    @Test
    void shouldRejectMissingIdentityReference() {

        var row = validRow(
                "UNCLASSIFIED",
                "PENDING_REVIEW");

        when(row.consumerId()).thenReturn(null);

        assertTrue(ConsumerContextService
                .evaluateLegacyAccess(row, NOW)
                .isEmpty());
    }

    @Test
    void shouldRejectActiveCredentialWithRevocationTimestamp() {

        var row = validRow(
                "UNCLASSIFIED",
                "PENDING_REVIEW");

        when(row.revokedAt()).thenReturn(
                OffsetDateTime.ofInstant(
                        NOW,
                        ZoneOffset.UTC));

        assertTrue(
                ConsumerContextService
                        .evaluateLegacyAccess(row, NOW)
                        .isEmpty());
    }

    @Test
    void shouldResolveUsingNormalizedKeyHash() {

        ApiKeyRepository repository = mock(ApiKeyRepository.class);

        var row = validRow(
                "EXTERNAL",
                "ACTIVE");

        when(repository.findByHash(any(byte[].class)))
                .thenReturn(Optional.of(row));

        var service = new ConsumerContextService(repository);

        String key = "cl_test_hash_lookup";

        assertTrue(
                service.resolveLegacyAccess(
                        "  " + key + "  ")
                        .isPresent());

        var captor = ArgumentCaptor.forClass(
                byte[].class);

        verify(repository)
                .findByHash(captor.capture());

        assertArrayEquals(
                ApiKeyHasher.hash(key),
                captor.getValue());

        verifyNoMoreInteractions(repository);
    }
}