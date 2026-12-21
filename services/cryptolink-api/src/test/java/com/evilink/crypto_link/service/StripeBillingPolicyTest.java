package com.evilink.crypto_link.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.*;

class StripeBillingPolicyTest {

    @ParameterizedTest
    @CsvSource({
        "LIVE, true",
        "TEST, false"
    })
    void shouldResolveConfiguredEnvironment(
        String mode,
        boolean expected
    ) {
        assertEquals(
            expected,
            StripeBillingPolicy.expectedLive(mode)
        );
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"UNKNOWN", "DEV"})
    void shouldRejectUnsupportedEnvironment(String mode) {

        assertThrows(
            IllegalStateException.class,
            () -> StripeBillingPolicy.expectedLive(mode)
        );
    }

    @Test
    void shouldAllowMatchingApiKeyMode() {

        assertDoesNotThrow(() ->
            StripeBillingPolicy.requireApiKeyMode(
                "TEST",
                "sk_test_placeholder"
            )
        );
    }

    @Test
    void shouldRejectTestKeyInProduction() {

        assertThrows(
            IllegalStateException.class,
            () -> StripeBillingPolicy.requireApiKeyMode(
                "LIVE",
                "sk_test_placeholder"
            )
        );
    }

    @Test
    void shouldRejectLiveKeyInTest() {

        assertThrows(
            IllegalStateException.class,
            () -> StripeBillingPolicy.requireApiKeyMode(
                "TEST",
                "sk_live_placeholder"
            )
        );
    }

    @Test
    void shouldRejectTestObjectInProduction() {

        assertThrows(
            IllegalStateException.class,
            () -> StripeBillingPolicy.requireObjectMode(
                "LIVE",
                false
            )
        );
    }

    @Test
    void shouldRejectMissingObjectEnvironment() {

        assertThrows(
            IllegalStateException.class,
            () -> StripeBillingPolicy.requireObjectMode(
                "LIVE",
                null
            )
        );
    }

    @ParameterizedTest
    @CsvSource({
        "complete, paid, active, false, PROVISION",
        "complete, paid, active, true, PROVISION",
        "complete, unpaid, incomplete, false, WAIT_PAYMENT",
        "complete, no_payment_required, trialing, false, REVIEW_REQUIRED",
        "complete, paid, canceled, false, REVIEW_REQUIRED",
        "complete, paid, unpaid, false, REVIEW_REQUIRED"
    })
    void shouldEvaluateCheckout(
        String sessionStatus,
        String paymentStatus,
        String subscriptionStatus,
        boolean async,
        StripeBillingPolicy.Decision expected
    ) {

        assertEquals(
            expected,
            StripeBillingPolicy.evaluateCheckout(
                sessionStatus,
                paymentStatus,
                subscriptionStatus,
                async
            )
        );
    }

    @ParameterizedTest
    @CsvSource({
        "open, paid, active, false",
        "complete, unpaid, active, true",
        "complete, unknown, active, false",
        "complete, paid, incomplete, false"
    })
    void shouldRejectInconsistentCheckout(
        String sessionStatus,
        String paymentStatus,
        String subscriptionStatus,
        boolean async
    ) {

        assertThrows(
            IllegalStateException.class,
            () -> StripeBillingPolicy.evaluateCheckout(
                sessionStatus,
                paymentStatus,
                subscriptionStatus,
                async
            )
        );
    }
}