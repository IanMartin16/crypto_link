package com.evilink.crypto_link.security;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class LegacyAuthenticationServiceTest {

    private ConsumerContextService contexts;

    private EntitlementService entitlements;

    private LegacyAuthenticationService service;

    private static final String TEST_KEY = "cl_test_authentication";

    @BeforeEach
    void setUp() {

        contexts = mock(ConsumerContextService.class);

        entitlements = new EntitlementService();

        service = new LegacyAuthenticationService(
                contexts,
                entitlements);
    }

    private ConsumerContext context(
            ConsumerType type,
            ApiKeyStore.Plan plan) {

        return new ConsumerContext(
                UUID.randomUUID(),
                UUID.randomUUID(),
                type,
                plan,
                null);
    }

    private void configureIdentity(
            ConsumerType type,
            ApiKeyStore.Plan plan) {

        when(contexts.resolveLegacyAccess(TEST_KEY))
                .thenReturn(
                        Optional.of(
                                new ConsumerContextService.LegacyAccess(
                                        plan,
                                        Optional.of(
                                                context(type, plan)))));
    }

    @Test
    void shouldResolveExternalFreeConsumer() {

        configureIdentity(
                ConsumerType.EXTERNAL,
                ApiKeyStore.Plan.FREE);

        var access = service.resolve(TEST_KEY)
                .orElseThrow();

        assertTrue(access.isIdentityBacked());

        assertEquals(
                60,
                access.limits().requestsPerMinute());

        assertEquals(
                2,
                access.limits().maxPriceSymbols());

        assertFalse(access.limits().allowsSse());
    }

    @Test
    void shouldPreserveInternalPortalLimits() {

        configureIdentity(
                ConsumerType.INTERNAL,
                ApiKeyStore.Plan.PRO);

        var access = service.resolve(TEST_KEY)
                .orElseThrow();

        assertTrue(access.isIdentityBacked());

        assertEquals(
                1200,
                access.limits().requestsPerMinute());

        assertEquals(
                25,
                access.limits().maxPriceSymbols());

        assertEquals(
                10,
                access.limits().sseConnections());
    }

    @Test
    void shouldPreserveDevelopmentLimits() {

        configureIdentity(
                ConsumerType.DEVELOPMENT,
                ApiKeyStore.Plan.BUSINESS);

        var access = service.resolve(TEST_KEY)
                .orElseThrow();

        assertTrue(access.isIdentityBacked());

        assertEquals(
                600,
                access.limits().requestsPerMinute());

        assertEquals(
                15,
                access.limits().maxPriceSymbols());
    }

    @Test
    void shouldPreservePendingLegacyCompatibility() {

        when(contexts.resolveLegacyAccess(TEST_KEY))
                .thenReturn(
                        Optional.of(
                                new ConsumerContextService.LegacyAccess(
                                        ApiKeyStore.Plan.BUSINESS,
                                        Optional.empty())));

        var access = service.resolve(TEST_KEY)
                .orElseThrow();

        assertFalse(access.isIdentityBacked());

        assertEquals(
                600,
                access.limits().requestsPerMinute());

        assertEquals(
                5,
                access.limits().sseConnections());
    }

    @Test
    void shouldRejectUnresolvedCredential() {

        when(contexts.resolveLegacyAccess(TEST_KEY))
                .thenReturn(Optional.empty());

        assertTrue(
                service.resolve(TEST_KEY).isEmpty());

        verify(contexts, times(1))
                .resolveLegacyAccess(TEST_KEY);
    }

    @Test
    void shouldRejectInconsistentAccessContext() {

        when(contexts.resolveLegacyAccess(TEST_KEY))
                .thenReturn(
                        Optional.of(
                                new ConsumerContextService.LegacyAccess(
                                        ApiKeyStore.Plan.PRO,
                                        Optional.of(
                                                context(
                                                        ConsumerType.EXTERNAL,
                                                        ApiKeyStore.Plan.FREE)))));

        assertTrue(
                service.resolve(TEST_KEY).isEmpty());
    }

    @Test
    void shouldKeepInternalConsumerOutsideCommercialPolicy() {

        var context = context(
                ConsumerType.INTERNAL,
                ApiKeyStore.Plan.PRO);

        assertTrue(
                entitlements.resolve(context).isEmpty());
    }
}