package com.evilink.crypto_link.service;

import org.springframework.http.HttpHeaders;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClientResponseException;

import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.concurrent.atomic.AtomicLong;

final class KeylessProviderCooldown {

    private static final long TRANSIENT_DELAY_MS = 30_000;

    private static final long RATE_LIMIT_DELAY_MS = 60_000;

    private final AtomicLong retryNotBefore = new AtomicLong(0);

    boolean isActive(long nowMs) {

        return nowMs < retryNotBefore.get();
    }

    void onFailure(RuntimeException exception, long nowMs) {

        long delay;

        long retryAfter = 0;

        if (exception instanceof ResourceAccessException) {

            // Connection failure or timeout

            delay = TRANSIENT_DELAY_MS;

        } else if (exception instanceof RestClientResponseException response) {

            int status = response.getStatusCode().value();

            if (status == 429 || status == 403) {

                delay = RATE_LIMIT_DELAY_MS;

            } else if (status >= 500 && status <= 599) {

                delay = TRANSIENT_DELAY_MS;

            } else {

                // Request errors must not disable the provider.

                return;
            }

            retryAfter = resolveRetryAfter(
                    response,
                    nowMs);

        } else {

            // Do not activate cooldown for validation,
            // catalog or unrelated application errors.

            return;
        }

        long deadline = Math.max(
                nowMs + delay,
                retryAfter);

        // Concurrent failures can extend the deadline,
        // but never shorten it.

        retryNotBefore.accumulateAndGet(
                deadline,
                Math::max);
    }

    private long resolveRetryAfter(
            RestClientResponseException response,
            long nowMs) {

        HttpHeaders headers = response.getResponseHeaders();

        if (headers == null) {
            return 0;
        }

        String value = headers.getFirst(HttpHeaders.RETRY_AFTER);

        if (value == null || value.isBlank()) {
            return 0;
        }

        value = value.trim();

        // Retry-After expressed in seconds

        try {

            long seconds = Long.parseLong(value);

            if (seconds < 0) {
                return 0;
            }

            return Math.addExact(
                    nowMs,
                    Math.multiplyExact(seconds, 1_000L));

        } catch (NumberFormatException ignored) {

            // Try the HTTP date representation.

        } catch (ArithmeticException ignored) {

            return 0;
        }

        // Retry-After expressed as an HTTP date

        try {

            return ZonedDateTime.parse(
                    value,
                    DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli();

        } catch (DateTimeParseException | ArithmeticException ignored) {

            return 0;
        }
    }
}