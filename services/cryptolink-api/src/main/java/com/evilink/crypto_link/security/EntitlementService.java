package com.evilink.crypto_link.security;

import org.springframework.stereotype.Service;

import java.util.Optional;
import java.util.Set;

@Service
public class EntitlementService {

    public Optional<PlanLimits> resolve(
            ConsumerContext context) {

        if (context == null) {
            return Optional.empty();
        }

        if (context.consumerType() != ConsumerType.EXTERNAL) {
            return Optional.empty();
        }

        ApiKeyStore.Plan plan = context.plan();

        if (plan == null) {
            return Optional.empty();
        }

        Set<Capability> capabilities =
                plan.sseConnections > 0

                ? Set.of(
                        Capability.LEGACY_MARKET_DATA,
                        Capability.LEGACY_SSE
                )

                : Set.of(
                        Capability.LEGACY_MARKET_DATA
                );

        return Optional.of(
                new PlanLimits(
                        plan.requestsPerMinute,
                        plan.maxSymbols,
                        plan.sseConnections,
                        capabilities
                )
        );
    }
}