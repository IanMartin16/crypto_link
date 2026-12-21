package com.evilink.crypto_link.security;

import java.time.Instant;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

final class FixedWindowCounter {

    private static final long WINDOW_SECONDS = 60;

    private final ConcurrentHashMap<String, Window> windows =
            new ConcurrentHashMap<>();

    private final LongSupplier epochSeconds;

    FixedWindowCounter() {
        this(() -> Instant.now().getEpochSecond());
    }

    FixedWindowCounter(LongSupplier epochSeconds) {
        this.epochSeconds = Objects.requireNonNull(epochSeconds);
    }

    private record Window(
            long minute,
            int used,
            boolean allowed
    ) {}

    record Decision(
            boolean allowed,
            int limit,
            int used,
            long resetAtEpochSecond
    ) {

        public int remaining() {
            return Math.max(0, limit - used);
        }
    }

    Decision acquire(String subject, int limit) {

        if (subject == null || subject.isBlank()) {
            throw new IllegalArgumentException(
                    "Rate limit subject is required"
            );
        }

        if (limit <= 0) {
            throw new IllegalArgumentException(
                    "Rate limit must be positive"
            );
        }

        Window result = windows.compute(
                subject,
                (key, previous) -> {

                    long currentMinute = currentMinute();

                    if (previous == null
                            || currentMinute > previous.minute()) {

                        return new Window(
                                currentMinute,
                                1,
                                true
                        );
                    }

                    if (previous.used() >= limit) {

                        return new Window(
                                previous.minute(),
                                previous.used(),
                                false
                        );
                    }

                    return new Window(
                            previous.minute(),
                            previous.used() + 1,
                            true
                    );
                }
        );

        return new Decision(
                result.allowed(),
                limit,
                result.used(),
                (result.minute() + 1) * WINDOW_SECONDS
        );
    }

    void cleanup() {

        long cutoff = currentMinute() - 1;

        windows.forEach((subject, ignored) ->
                windows.computeIfPresent(
                        subject,
                        (key, window) ->
                                window.minute() < cutoff
                                        ? null
                                        : window
                )
        );
    }

    int trackedSubjects() {
        return windows.size();
    }

    private long currentMinute() {

        return Math.floorDiv(
                epochSeconds.getAsLong(),
                WINDOW_SECONDS
        );
    }
}