package com.evilink.crypto_link.security;

import org.junit.jupiter.api.Test;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

class RateLimiterTest {

    private final AtomicLong clock = new AtomicLong(120);

    private final FixedWindowCounter counter =
            new FixedWindowCounter(clock::get);

    private final RateLimiter limiter =
            new RateLimiter(counter);

    @Test
    void shouldPreserveLegacyDecisionContract() {

        var decision = limiter.check("cl_test", 60);

        assertTrue(decision.allowed());
        assertEquals(1, decision.used());
        assertEquals(60, decision.limit());
        assertEquals(59, decision.remaining());
        assertEquals(180L, decision.resetEpochSec());
    }

    @Test
    void shouldNormalizeLegacyApiKey() {

        limiter.check("cl_test", 1);

        var decision = limiter.check(" cl_test ", 1);

        assertFalse(decision.allowed());
        assertEquals(1, decision.used());
    }

    @Test
    void shouldRejectLegacyRequestsAboveLimit() {

        for (int i = 0; i < 60; i++) {
            assertTrue(
                    limiter.check("cl_test", 60).allowed()
            );
        }

        var rejected = limiter.check("cl_test", 60);

        assertFalse(rejected.allowed());
        assertEquals(60, rejected.used());
        assertEquals(0, rejected.remaining());
    }

    @Test
    void shouldPreserveConsumerBudgetAfterCredentialRotation() {

        UUID consumerId = UUID.randomUUID();

        ConsumerContext beforeRotation =
                new ConsumerContext(
                        consumerId,
                        UUID.randomUUID(),
                        ConsumerType.EXTERNAL,
                        ApiKeyStore.Plan.FREE,
                        null
                );

        ConsumerContext afterRotation =
                new ConsumerContext(
                        consumerId,
                        UUID.randomUUID(),
                        ConsumerType.EXTERNAL,
                        ApiKeyStore.Plan.FREE,
                        null
                );

        assertNotEquals(
                beforeRotation.credentialId(),
                afterRotation.credentialId()
        );

        var first = limiter.checkConsumer(
                beforeRotation.consumerId(), 1
        );

        var second = limiter.checkConsumer(
                afterRotation.consumerId(), 1
        );

        assertTrue(first.allowed());
        assertFalse(second.allowed());
        assertEquals(1, second.used());
    }

    @Test
    void shouldIsolateDifferentConsumers() {

        UUID consumerA = UUID.randomUUID();
        UUID consumerB = UUID.randomUUID();

        limiter.checkConsumer(consumerA, 1);

        assertFalse(
                limiter.checkConsumer(consumerA, 1)
                        .allowed()
        );

        assertTrue(
                limiter.checkConsumer(consumerB, 1)
                        .allowed()
        );
    }

    @Test
    void shouldResetConsumerBudgetAtNextMinute() {

        UUID consumerId = UUID.randomUUID();

        limiter.checkConsumer(consumerId, 1);

        assertFalse(
                limiter.checkConsumer(consumerId, 1)
                        .allowed()
        );

        clock.addAndGet(60);

        var decision = limiter.checkConsumer(
                consumerId, 1
        );

        assertTrue(decision.allowed());
        assertEquals(1, decision.used());
        assertEquals(240L, decision.resetEpochSec());
    }

    @Test
    void shouldDelegateCleanupToCounter() {

        UUID consumerId = UUID.randomUUID();

        limiter.checkConsumer(consumerId, 60);

        assertEquals(1, counter.trackedSubjects());

        clock.addAndGet(180);

        limiter.cleanup();

        assertEquals(0, counter.trackedSubjects());
    }

    @Test
    void shouldRejectInvalidIdentityOrLimit() {

        assertThrows(
                IllegalArgumentException.class,
                () -> limiter.check(null, 60)
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> limiter.check(" ", 60)
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> limiter.checkConsumer(null, 60)
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> limiter.checkConsumer(
                        UUID.randomUUID(), 0
                )
        );
    }

    @Test
    void shouldKeepLegacyAndConsumerNamespacesSeparate() {

        UUID consumerId = UUID.randomUUID();

        limiter.check(consumerId.toString(), 1);

        assertTrue(
                limiter.checkConsumer(consumerId, 1)
                        .allowed()
        );

        assertEquals(2, counter.trackedSubjects());
    }
}