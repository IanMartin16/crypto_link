package com.evilink.crypto_link.service;

import java.util.Locale;

public final class StripeBillingPolicy {

    private StripeBillingPolicy() {}

    public enum Decision {
        PROVISION,
        WAIT_PAYMENT,
        REVIEW_REQUIRED
    }

    public static boolean expectedLive(String mode) {

        String normalized = mode == null
            ? ""
            : mode.trim().toUpperCase(Locale.ROOT);

        return switch (normalized) {

            case "LIVE" -> true;
            case "TEST" -> false;

            default -> throw new IllegalStateException(
                "Stripe mode must be explicitly configured"
            );
        };
    }

    public static void requireApiKeyMode(
        String mode,
        String secretKey
    ) {

        String expectedPrefix = expectedLive(mode)
            ? "sk_live_"
            : "sk_test_";

        if (secretKey == null
                || !secretKey.startsWith(expectedPrefix)
                || secretKey.length() <= expectedPrefix.length()) {

            throw new IllegalStateException(
                "Stripe secret key does not match configured mode"
            );
        }
    }

    public static void requireObjectMode(
        String mode,
        Boolean live
    ) {

        if (live == null || live != expectedLive(mode)) {

            throw new IllegalStateException(
                "Stripe object environment mismatch"
            );
        }
    }

    public static Decision evaluateCheckout(
        String sessionStatus,
        String paymentStatus,
        String subscriptionStatus,
        boolean asyncPaymentSucceeded
    ) {

        if (!"complete".equals(sessionStatus)) {

            throw new IllegalStateException(
                "Stripe checkout session is not complete"
            );
        }

        if ("unpaid".equals(paymentStatus)) {

            if (asyncPaymentSucceeded) {
                throw new IllegalStateException(
                    "Async payment not yet confirmed"
                );
            }

            return Decision.WAIT_PAYMENT;
        }

        if ("no_payment_required".equals(paymentStatus)) {
            return Decision.REVIEW_REQUIRED;
        }

        if (!"paid".equals(paymentStatus)) {

            throw new IllegalStateException(
                "Unexpected Stripe payment status"
            );
        }

        if ("active".equals(subscriptionStatus)) {
            return Decision.PROVISION;
        }

        if ("canceled".equals(subscriptionStatus)
                || "incomplete_expired".equals(subscriptionStatus)
                || "trialing".equals(subscriptionStatus)
                || "paused".equals(subscriptionStatus)
                || "unpaid".equals(subscriptionStatus)) {

            return Decision.REVIEW_REQUIRED;
        }

        throw new IllegalStateException(
            "Subscription is not eligible for provisioning"
        );
    }
}