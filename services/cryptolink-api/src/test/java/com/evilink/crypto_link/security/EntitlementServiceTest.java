package com.evilink.crypto_link.security;

import org.junit.jupiter.api.Test;

import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class EntitlementServiceTest {

    private final EntitlementService service =
            new EntitlementService();

    @Test
    void shouldResolveFreePlan() {

        PlanLimits limits = service.resolve(
                external(ApiKeyStore.Plan.FREE)
        ).orElseThrow();

        assertEquals(60, limits.requestsPerMinute());
        assertEquals(2, limits.maxPriceSymbols());
        assertEquals(0, limits.sseConnections());

        assertTrue(
                limits.allows(Capability.LEGACY_MARKET_DATA)
        );

        assertFalse(limits.allowsSse());
    }

    @Test
    void shouldResolveBusinessPlan() {

        PlanLimits limits = service.resolve(
                external(ApiKeyStore.Plan.BUSINESS)
        ).orElseThrow();

        assertEquals(600, limits.requestsPerMinute());
        assertEquals(15, limits.maxPriceSymbols());
        assertEquals(5, limits.sseConnections());
        assertTrue(limits.allowsSse());
    }

    @Test
    void shouldResolveProPlan() {

        PlanLimits limits = service.resolve(
                external(ApiKeyStore.Plan.PRO)
        ).orElseThrow();

        assertEquals(1200, limits.requestsPerMinute());
        assertEquals(25, limits.maxPriceSymbols());
        assertEquals(10, limits.sseConnections());
        assertTrue(limits.allowsSse());
    }

    @Test
    void shouldAllowExactSymbolLimit() {

        PlanLimits limits = service.resolve(
                external(ApiKeyStore.Plan.PRO)
        ).orElseThrow();

        assertTrue(limits.allowsPriceSymbols(25));
    }

    @Test
    void shouldRejectExcessiveSymbols() {

        PlanLimits limits = service.resolve(
                external(ApiKeyStore.Plan.PRO)
        ).orElseThrow();

        assertFalse(limits.allowsPriceSymbols(26));
    }

    @Test
    void shouldRejectInvalidSymbolCount() {

        PlanLimits limits = service.resolve(
                external(ApiKeyStore.Plan.FREE)
        ).orElseThrow();

        assertFalse(limits.allowsPriceSymbols(0));
        assertFalse(limits.allowsPriceSymbols(-1));
    }

    @Test
    void shouldRejectNullContext() {

        assertTrue(service.resolve(null).isEmpty());
    }

    @Test
    void shouldRejectExternalConsumerWithoutPlan() {

        assertTrue(
                service.resolve(external(null)).isEmpty()
        );
    }

    @Test
    void shouldRejectUnclassifiedConsumer() {

        ConsumerContext context = new ConsumerContext(
                UUID.randomUUID(),
                UUID.randomUUID(),
                ConsumerType.UNCLASSIFIED,
                ApiKeyStore.Plan.PRO,
                null
        );

        assertTrue(service.resolve(context).isEmpty());
    }

    @Test
    void shouldNotGrantInternalPermissionsAutomatically() {

        ConsumerContext context = new ConsumerContext(
                UUID.randomUUID(),
                UUID.randomUUID(),
                ConsumerType.INTERNAL,
                null,
                null
        );

        assertTrue(service.resolve(context).isEmpty());
    }

    @Test
    void shouldNotGrantDevelopmentPermissionsAutomatically() {

        ConsumerContext context = new ConsumerContext(
                UUID.randomUUID(),
                UUID.randomUUID(),
                ConsumerType.DEVELOPMENT,
                ApiKeyStore.Plan.PRO,
                null
        );

        assertTrue(service.resolve(context).isEmpty());
    }

    @Test
    void shouldRejectInvalidPlanLimits() {

        assertThrows(
                IllegalArgumentException.class,
                () -> new PlanLimits(
                        -1,
                        2,
                        0,
                        Set.of()
                )
        );
    }

    @Test
    void shouldPreventModificationOfCapabilities() {

        PlanLimits limits = service.resolve(
                external(ApiKeyStore.Plan.FREE)
        ).orElseThrow();

        assertThrows(
                UnsupportedOperationException.class,
                () -> limits.capabilities().add(
                        Capability.LEGACY_SSE
                )
        );
    }

    private ConsumerContext external(ApiKeyStore.Plan plan) {

        return new ConsumerContext(
                UUID.randomUUID(),
                UUID.randomUUID(),
                ConsumerType.EXTERNAL,
                plan,
                null
        );
    }
}