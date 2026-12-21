package com.evilink.crypto_link.security;

import com.evilink.crypto_link.persistence.ApiKeyRepository;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.time.OffsetDateTime;

@Service
public class CredentialLifecycleService {

    private final ApiKeyRepository repository;

    public CredentialLifecycleService(
            ApiKeyRepository repository) {

        this.repository = repository;
    }

    public record IssuedCredential(
            UUID consumerId,
            UUID credentialId,
            String apiKey,
            Instant expiresAt
    ) {

        @Override
        public String toString() {

            return "IssuedCredential[consumerId="
                    + consumerId
                    + ", credentialId="
                    + credentialId
                    + ", apiKey=REDACTED"
                    + ", expiresAt="
                    + expiresAt
                    + "]";
        }
    }

    @Transactional
    public Optional<IssuedCredential> rotate(
            String currentKey) {

        if (currentKey == null || currentKey.isBlank()) {
            return Optional.empty();
        }

        byte[] hash = ApiKeyHasher.hash(
                currentKey.trim()
        );

        // 1. Acquire database locks

        var row = repository.findByHashForUpdate(hash)
                .orElse(null);

        if (row == null) {
            return Optional.empty();
        }

        // 2. Revalidate credential and consumer

        var context = ConsumerContextService
                .evaluate(row, Instant.now())
                .orElse(null);

        if (context == null || !context.isExternal()) {
            return Optional.empty();
        }

        // 3. Generate replacement credential

        String newApiKey = ApiKeyGenerator.generate();

        UUID newCredentialId = UUID.randomUUID();

        // 4. Revoke previous credential

        int revoked = repository.revokeForRotation(
                context.credentialId(),
                context.consumerId()
        );

        if (revoked != 1) {
            throw new IllegalStateException(
                    "Credential revocation failed"
            );
        }

        // 5. Persist replacement credential

        int inserted = repository.insertCredential(
                newApiKey,
                newCredentialId,
                context.consumerId(),
                context.plan().name(),
                row.expiresAt()
        );

        if (inserted != 1) {
            throw new IllegalStateException(
                    "Credential insertion failed"
            );
        }

        // 6. Preserve legacy commercial association

        repository.moveLegacyFulfillment(
                context.credentialId(),
                context.consumerId(),
                newApiKey
        );

        // 7. Return newly issued credential

        return Optional.of(
                new IssuedCredential(
                        context.consumerId(),
                        newCredentialId,
                        newApiKey,
                        context.expiresAt()
                )
        );
    }

    @Transactional
    public IssuedCredential createExternal(
            ApiKeyStore.Plan plan,
            OffsetDateTime expiresAt) {

        if (plan == null) {
             throw new IllegalArgumentException(
                    "Consumer plan is required"
             );
        }

        if (expiresAt != null
                && !expiresAt.toInstant()
                        .isAfter(Instant.now())) {

            throw new IllegalArgumentException(
                    "Expiration must be in the future"
            );
        }

        UUID consumerId = UUID.randomUUID();

        UUID credentialId = UUID.randomUUID();

        String apiKey = ApiKeyGenerator.generate();

        // 1. Create consumer identity

        int consumers = repository.insertExternalConsumer(
                consumerId,
                plan.name()
        );

        if (consumers != 1) {
            throw new IllegalStateException(
                    "Consumer creation failed"
            );
        }

        // 2. Create initial credential

        int credentials = repository.insertCredential(
                apiKey,
                credentialId,
                consumerId,
                plan.name(),
                expiresAt
        );

        if (credentials != 1) {
            throw new IllegalStateException(
                    "Credential creation failed"
            );
        }

        // 3. Return issued credential

        return new IssuedCredential(
                consumerId,
                credentialId,
                apiKey,
                expiresAt == null
                        ? null
                        : expiresAt.toInstant()
        );
    }

    @Transactional
    public boolean revoke(
            UUID consumerId,
            UUID credentialId) {

        if (consumerId == null
                || credentialId == null) {

            throw new IllegalArgumentException(
                    "Consumer and credential IDs are required"
            );
        }

        int updated = repository.revokeCredential(
                consumerId,
                credentialId
        );

        if (updated > 1) {
            throw new IllegalStateException(
                    "Unexpected credential revocation count"
            );
        }

        return updated == 1;
    }
}