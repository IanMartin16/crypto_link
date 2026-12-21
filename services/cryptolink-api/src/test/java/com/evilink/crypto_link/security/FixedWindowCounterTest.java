package com.evilink.crypto_link.security;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

class FixedWindowCounterTest {

    private final AtomicLong clock = new AtomicLong(120);

    private final FixedWindowCounter counter =
            new FixedWindowCounter(clock::get);

    @Test
    void shouldAllowRequestsWithinLimit() {

        var result = counter.acquire("consumer-A", 60);

        assertTrue(result.allowed());
        assertEquals(1, result.used());
        assertEquals(59, result.remaining());
        assertEquals(180L, result.resetAtEpochSecond());
    }

    @Test
    void shouldRejectRequestsAboveLimit() {

        for (int i = 0; i < 60; i++) {
            assertTrue(
                    counter.acquire("consumer-A", 60).allowed()
            );
        }

        var rejected = counter.acquire("consumer-A", 60);

        assertFalse(rejected.allowed());
        assertEquals(60, rejected.used());
        assertEquals(0, rejected.remaining());
    }

    @Test
    void shouldResetAtNextMinute() {

        counter.acquire("consumer-A", 1);

        assertFalse(
                counter.acquire("consumer-A", 1).allowed()
        );

        clock.addAndGet(60);

        var result = counter.acquire("consumer-A", 1);

        assertTrue(result.allowed());
        assertEquals(1, result.used());
        assertEquals(240L, result.resetAtEpochSecond());
    }

    @Test
    void shouldIsolateConsumerBudgets() {

        counter.acquire("consumer-A", 1);

        assertFalse(
                counter.acquire("consumer-A", 1).allowed()
        );

        assertTrue(
                counter.acquire("consumer-B", 1).allowed()
        );
    }

    @Test
    void shouldPreserveUsageAfterPlanChange() {

        for (int i = 0; i < 5; i++) {
            counter.acquire("consumer-A", 10);
        }

        var downgraded = counter.acquire("consumer-A", 3);

        assertFalse(downgraded.allowed());
        assertEquals(5, downgraded.used());
        assertEquals(0, downgraded.remaining());

        var upgraded = counter.acquire("consumer-A", 20);

        assertTrue(upgraded.allowed());
        assertEquals(6, upgraded.used());
        assertEquals(14, upgraded.remaining());
    }

    @Test
    void shouldRemoveInactiveConsumers() {

        counter.acquire("consumer-A", 60);

        clock.addAndGet(180);

        counter.acquire("consumer-B", 60);

        counter.cleanup();

        assertEquals(1, counter.trackedSubjects());

        assertEquals(
                2,
                counter.acquire("consumer-B", 60).used()
        );
    }

    @Test
    void shouldRejectInvalidArguments() {

        assertThrows(
                IllegalArgumentException.class,
                () -> counter.acquire(null, 60)
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> counter.acquire("", 60)
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> counter.acquire("consumer-A", 0)
        );
    }

    @Test
    void shouldEnforceLimitUnderConcurrentRequests()
            throws Exception {

        var executor = Executors.newFixedThreadPool(8);

        try {

            List<Callable<Integer>> tasks = new ArrayList<>();

            for (int thread = 0; thread < 8; thread++) {

                tasks.add(() -> {

                    int accepted = 0;

                    for (int request = 0; request < 100; request++) {

                        if (counter.acquire(
                                "consumer-A", 60
                        ).allowed()) {

                            accepted++;
                        }
                    }

                    return accepted;
                });
            }

            var results = executor.invokeAll(
                    tasks, 10, TimeUnit.SECONDS
            );

            int totalAccepted = 0;

            for (var result : results) {
                totalAccepted += result.get();
            }

            assertEquals(60, totalAccepted);

            var finalDecision =
                    counter.acquire("consumer-A", 60);

            assertFalse(finalDecision.allowed());
            assertEquals(60, finalDecision.used());

        } finally {
            executor.shutdownNow();
        }
    }
}