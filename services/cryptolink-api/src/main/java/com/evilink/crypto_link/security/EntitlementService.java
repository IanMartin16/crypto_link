package com.evilink.crypto_link.security;

import java.util.Optional;
import java.util.Set;

import org.springframework.stereotype.Service;

@Service
public class EntitlementService {

    /**
     * Commercial entitlements.
     * Reserved for external consumers.
     */
    public Optional<PlanLimits> resolve(
            ConsumerContext context) {

        if (context == null
                || !context.isExternal()
                || context.plan() == null) {

            return Optional.empty();
        }

        return Optional.of(
                limitsFor(context.plan()));
    }

    /**
     * Compatibility policy for existing V1 consumers.
     *
     * Internal and development consumers retain their
     * currently assigned limits without receiving
     * additional commercial capabilities.
     */
    public Optional<PlanLimits> resolveLegacy(
            ConsumerContextService.LegacyAccess access) {

        if (access == null
                || access.plan() == null
                || access.consumerContext() == null) {

            return Optional.empty();
        }

        if (access.consumerContext().isPresent()) {

            ConsumerContext context = access.consumerContext().get();

            if (context.plan() != access.plan()) {
                return Optional.empty();
            }

            if (!context.isExternal()
                    && !context.isInternal()
                    && !context.isDevelopment()) {

                return Optional.empty();
            }
        }

        return Optional.of(
                limitsFor(access.plan()));
    }

    private PlanLimits limitsFor(
            ApiKeyStore.Plan plan) {

        Set<Capability> capabilities = plan.sseConnections > 0

                ? Set.of(
                        Capability.LEGACY_MARKET_DATA,
                        Capability.LEGACY_SSE)

                : Set.of(
                        Capability.LEGACY_MARKET_DATA);

        return new PlanLimits(
                plan.requestsPerMinute,
                plan.maxSymbols,
                plan.sseConnections,
                capabilities);
    }
}