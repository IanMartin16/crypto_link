package com.evilink.crypto_link.security;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.HexFormat;
import java.util.Objects;
import java.util.UUID;

@Component
public class RateLimiter {

    private final FixedWindowCounter counter;

    public RateLimiter() {
        this(new FixedWindowCounter());
    }

    // Constructor for unit testing
    RateLimiter(FixedWindowCounter counter) {
        this.counter = Objects.requireNonNull(counter);
    }

    public record Decision(
            boolean allowed,
            int used,
            int limit,
            long resetEpochSec
    ) {

        public int remaining() {
            return Math.max(0, limit - used);
        }
    }

    // Legacy compatibility
    public Decision check(
            String apiKey,
            int limitPerMinute) {

        if (apiKey == null || apiKey.isBlank()) {
            throw new IllegalArgumentException(
                    "API key is required"
            );
        }

        String normalizedKey = apiKey.trim();

        String fingerprint = HexFormat.of()
                .formatHex(ApiKeyHasher.hash(normalizedKey));

        return acquire(
                "legacy:" + fingerprint,
                limitPerMinute
        );
    }

    // Consumer-based rate limiting
    public Decision checkConsumer(
            UUID consumerId,
            int limitPerMinute) {

        if (consumerId == null) {
            throw new IllegalArgumentException(
                    "Consumer ID is required"
            );
        }

        return acquire(
                "consumer:" + consumerId,
                limitPerMinute
        );
    }

    private Decision acquire(
            String subject,
            int limitPerMinute) {

        var result = counter.acquire(
                subject,
                limitPerMinute
        );

        return new Decision(
                result.allowed(),
                result.used(),
                result.limit(),
                result.resetAtEpochSecond()
        );
    }

    @Scheduled(
        fixedRateString =
            "${cryptolink.ratelimit.cleanup-ms:60000}"
    )
    public void cleanup() {
        counter.cleanup();
    }
}