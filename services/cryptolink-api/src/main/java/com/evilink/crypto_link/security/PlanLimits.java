package com.evilink.crypto_link.security;

import java.util.Set;

public record PlanLimits(

        int requestsPerMinute,
        int maxPriceSymbols,
        int sseConnections,
        Set<Capability> capabilities

) {

    public PlanLimits {

        if (requestsPerMinute <= 0
                || maxPriceSymbols <= 0
                || sseConnections < 0) {

            throw new IllegalArgumentException(
                    "Invalid plan limits"
            );
        }

        capabilities = Set.copyOf(capabilities);
    }

    public boolean allows(Capability capability) {

        return capability != null
                && capabilities.contains(capability);
    }

    public boolean allowsPriceSymbols(int requestedSymbols) {

        return requestedSymbols > 0
                && requestedSymbols <= maxPriceSymbols;
    }

    public boolean allowsSse() {

        return sseConnections > 0
                && allows(Capability.LEGACY_SSE);
    }
}