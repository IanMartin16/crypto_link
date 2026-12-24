package com.evilink.crypto_link.security;

import org.springframework.stereotype.Service;

import java.util.Optional;

@Service
public class LegacyAuthenticationService {

    private final ConsumerContextService contexts;

    private final EntitlementService entitlements;

    public LegacyAuthenticationService(
            ConsumerContextService contexts,
            EntitlementService entitlements) {

        this.contexts = contexts;
        this.entitlements = entitlements;
    }

    public record Access(
            ApiKeyStore.Plan plan,
            PlanLimits limits,
            Optional<ConsumerContext> consumerContext) {

        public boolean isIdentityBacked() {
            return consumerContext.isPresent();
        }
    }

    public Optional<Access> resolve(String apiKey) {

        return contexts.resolveLegacyAccess(apiKey)

                .flatMap(access -> entitlements.resolveLegacy(access)

                        .map(limits -> new Access(
                                access.plan(),
                                limits,
                                access.consumerContext())));
    }
}