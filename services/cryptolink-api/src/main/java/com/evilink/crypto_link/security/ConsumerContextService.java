package com.evilink.crypto_link.security;

import com.evilink.crypto_link.persistence.ApiKeyRepository;
import com.evilink.crypto_link.persistence.ApiKeyRepository.CredentialConsumerRow;

import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.Locale;
import java.util.Optional;

@Service
public class ConsumerContextService {

    private final ApiKeyRepository repository;

    public ConsumerContextService(
            ApiKeyRepository repository) {

        this.repository = repository;
    }

    public Optional<ConsumerContext> resolve(String apiKey) {

        if (apiKey == null || apiKey.isBlank()) {
            return Optional.empty();
        }

        String normalizedKey = apiKey.trim();

        byte[] keyHash = ApiKeyHasher.hash(normalizedKey);

        return repository.findByHash(keyHash)
                .flatMap(row -> evaluate(row, Instant.now()));
    }

    static Optional<ConsumerContext> evaluate(
            CredentialConsumerRow row,
            Instant now) {

        // 1. Validate identity references

        if (row.consumerId() == null
                || row.credentialId() == null) {

            return Optional.empty();
        }

        // 2. Validate credential status

        CredentialStatus credentialStatus = parseEnum(
                CredentialStatus.class,
                row.credentialStatus());

        if (credentialStatus != CredentialStatus.ACTIVE
                || row.revokedAt() != null) {

            return Optional.empty();
        }

        // 3. Validate credential expiration

        Instant expiresAt = row.expiresAt() == null
                ? null
                : row.expiresAt().toInstant();

        if (expiresAt != null
                && !expiresAt.isAfter(now)) {

            return Optional.empty();
        }

        // 4. Validate consumer status

        ConsumerStatus consumerStatus = parseEnum(
                ConsumerStatus.class,
                row.consumerStatus());

        if (consumerStatus != ConsumerStatus.ACTIVE) {
            return Optional.empty();
        }

        // 5. Validate consumer type

        ConsumerType consumerType = parseEnum(
                ConsumerType.class,
                row.consumerType());

        if (consumerType == null
                || consumerType == ConsumerType.UNCLASSIFIED) {

            return Optional.empty();
        }

        // 6. Resolve effective commercial plan

        ApiKeyStore.Plan plan = parseEnum(
                ApiKeyStore.Plan.class,
                row.consumerPlan());

        if (row.consumerPlan() != null && plan == null) {
            return Optional.empty();
        }

        // 7. Validate external consumer plan

        if (consumerType == ConsumerType.EXTERNAL) {

            ApiKeyStore.Plan legacyPlan = parseEnum(
                    ApiKeyStore.Plan.class,
                    row.credentialPlan());

            if (plan == null || plan != legacyPlan) {
                return Optional.empty();
            }
        }

        // 8. Build authenticated consumer context

        return Optional.of(
                new ConsumerContext(
                        row.consumerId(),
                        row.credentialId(),
                        consumerType,
                        plan,
                        expiresAt));
    }

    private static <E extends Enum<E>> E parseEnum(
            Class<E> enumType,
            String value) {

        if (value == null || value.isBlank()) {
            return null;
        }

        try {

            return Enum.valueOf(
                    enumType,
                    value.trim().toUpperCase(Locale.ROOT));

        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    public record LegacyAccess(
            ApiKeyStore.Plan plan,
            Optional<ConsumerContext> consumerContext) {

        public boolean isIdentityBacked() {
            return consumerContext.isPresent();
        }
    }

    public Optional<LegacyAccess> resolveLegacyAccess(
            String apiKey) {

        if (apiKey == null || apiKey.isBlank()) {
            return Optional.empty();
        }

        byte[] keyHash = ApiKeyHasher.hash(
                apiKey.trim());

        return repository.findByHash(keyHash)
                .flatMap(row -> evaluateLegacyAccess(
                        row,
                        Instant.now()));
    }

    static Optional<LegacyAccess> evaluateLegacyAccess(
            CredentialConsumerRow row,
            Instant now) {

        if (row == null) {
            return Optional.empty();
        }

        // 1. Validate compatibility plan

        ApiKeyStore.Plan credentialPlan = parseEnum(
                ApiKeyStore.Plan.class,
                row.credentialPlan());

        ApiKeyStore.Plan consumerPlan = parseEnum(
                ApiKeyStore.Plan.class,
                row.consumerPlan());

        if (credentialPlan == null
                || credentialPlan != consumerPlan) {

            return Optional.empty();
        }

        // 2. Prefer authenticated consumer identity

        Optional<ConsumerContext> context = evaluate(row, now);

        if (context.isPresent()) {

            return Optional.of(
                    new LegacyAccess(
                            credentialPlan,
                            context));
        }

        // 3. Explicit legacy compatibility

        ConsumerType type = parseEnum(
                ConsumerType.class,
                row.consumerType());

        ConsumerStatus status = parseEnum(
                ConsumerStatus.class,
                row.consumerStatus());

        if (type != ConsumerType.UNCLASSIFIED
                || status != ConsumerStatus.PENDING_REVIEW) {

            return Optional.empty();
        }

        // 4. Validate identity references

        if (row.consumerId() == null
                || row.credentialId() == null) {

            return Optional.empty();
        }

        // 5. Validate legacy credential status

        CredentialStatus credentialStatus = parseEnum(
                CredentialStatus.class,
                row.credentialStatus());

        if (credentialStatus != CredentialStatus.ACTIVE
                || row.revokedAt() != null) {

            return Optional.empty();
        }

        // 6. Validate expiration

        if (row.expiresAt() != null
                && !row.expiresAt().toInstant().isAfter(now)) {

            return Optional.empty();
        }

        // 7. Grant temporary V1 compatibility only

        return Optional.of(
                new LegacyAccess(
                        credentialPlan,
                        Optional.empty()));
    }
}