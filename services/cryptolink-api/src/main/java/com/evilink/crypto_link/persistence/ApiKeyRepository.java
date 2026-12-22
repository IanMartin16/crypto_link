package com.evilink.crypto_link.persistence;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.jdbc.core.RowMapper;
import com.evilink.crypto_link.security.ApiKeyHasher;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

@Repository
public class ApiKeyRepository {

    private static final Set<String> ALLOWED_PLANS = Set.of("BUSINESS", "PRO");

    private static final Set<String> ALLOWED_STATUSES = Set.of("ACTIVE", "DISABLED");

    private final JdbcTemplate jdbc;

    public ApiKeyRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<ApiKeyRow> findByKey(String apiKey) {
        String sql = """
                    select api_key, plan, status, expires_at
                    from cryptolink_api_keys
                    where api_key = ?
                    limit 1
                """;

        List<ApiKeyRow> rows = jdbc.query(
                sql,
                (rs, rowNum) -> new ApiKeyRow(
                        rs.getString("api_key"),
                        rs.getString("plan"),
                        rs.getString("status"),
                        rs.getObject("expires_at", OffsetDateTime.class)),
                apiKey);

        return rows.stream().findFirst();
    }

    public int insertKey(
            String apiKey,
            String plan,
            String status,
            OffsetDateTime expiresAt) {
        String normalizedPlan = normalizePlan(plan);
        String normalizedStatus = normalizeStatus(status);

        if (apiKey == null || apiKey.isBlank()) {
            throw new IllegalArgumentException(
                    "CryptoLink API key cannot be blank");
        }

        return jdbc.update("""
                insert into cryptolink_api_keys(
                  api_key,
                  plan,
                  status,
                  expires_at,
                  created_at
                )
                values (?, ?, ?, ?, now())
                on conflict (api_key) do nothing
                """,
                apiKey,
                normalizedPlan,
                normalizedStatus,
                expiresAt);
    }

    public int updateStatus(String apiKey, String status) {
        String normalizedStatus = normalizeStatus(status);

        return jdbc.update("""
                update cryptolink_api_keys
                set status = ?
                where api_key = ?
                """,
                normalizedStatus,
                apiKey);
    }

    public int updatePlan(String apiKey, String plan) {
        String normalizedPlan = normalizePlan(plan);

        return jdbc.update("""
                update cryptolink_api_keys
                set plan = ?
                where api_key = ?
                """,
                normalizedPlan,
                apiKey);
    }

    public int updateExpiresAt(
            String apiKey,
            OffsetDateTime expiresAt) {
        return jdbc.update("""
                update cryptolink_api_keys
                set expires_at = ?
                where api_key = ?
                """,
                expiresAt,
                apiKey);
    }

    public int insertCredential(
            String apiKey,
            UUID credentialId,
            UUID consumerId,
            String plan,
            OffsetDateTime expiresAt) {

        String sql = """
                INSERT INTO public.cryptolink_api_keys (
                    api_key,
                    credential_id,
                    consumer_id,
                    key_hash,
                    key_prefix,
                    plan,
                    status,
                    expires_at,
                    created_at
                )
                VALUES (?, ?, ?, ?, ?, ?, 'ACTIVE', ?, NOW())
                """;

        return jdbc.update(
                sql,
                apiKey,
                credentialId,
                consumerId,
                ApiKeyHasher.hash(apiKey),
                apiKey.substring(0, 7),
                plan,
                expiresAt);
    }

    public Optional<ApiKeyRow> findActiveByKey(String apiKey) {
        return jdbc.query("""
                select api_key, plan, status, expires_at
                from cryptolink_api_keys
                where api_key = ?
                  and status = 'ACTIVE'
                  and (
                    expires_at is null
                    or expires_at > now()
                  )
                limit 1
                """,
                rs -> rs.next()
                        ? Optional.of(new ApiKeyRow(
                                rs.getString("api_key"),
                                rs.getString("plan"),
                                rs.getString("status"),
                                rs.getObject(
                                        "expires_at",
                                        OffsetDateTime.class)))
                        : Optional.empty(),
                apiKey);
    }

    public Optional<CredentialConsumerRow> findByHash(
            byte[] keyHash) {

        return findByHash(keyHash, false);
    }

    public Optional<CredentialConsumerRow> findByHashForUpdate(
            byte[] keyHash) {

        return findByHash(keyHash, true);
    }

    private Optional<CredentialConsumerRow> findByHash(
            byte[] keyHash,
            boolean forUpdate) {

        if (keyHash == null || keyHash.length != 32) {
            throw new IllegalArgumentException(
                    "Invalid SHA-256 hash length");
        }

        String sql = """
                SELECT
                    k.credential_id,
                    k.consumer_id,
                    k.plan AS credential_plan,
                    k.status AS credential_status,
                    k.expires_at,
                    k.revoked_at,
                    c.consumer_type,
                    c.plan AS consumer_plan,
                    c.status AS consumer_status
                FROM cryptolink_api_keys k
                JOIN cryptolink_consumers c
                    ON c.id = k.consumer_id
                WHERE k.key_hash = ?
                """;

        if (forUpdate) {
            sql += " FOR UPDATE OF c, k";
        }

        return jdbc.query(
                sql,
                ps -> ps.setBytes(1, keyHash),
                (rs, rowNum) -> new CredentialConsumerRow(
                        rs.getObject("credential_id", UUID.class),
                        rs.getObject("consumer_id", UUID.class),
                        rs.getString("credential_plan"),
                        rs.getString("credential_status"),
                        rs.getObject("expires_at", OffsetDateTime.class),
                        rs.getObject("revoked_at", OffsetDateTime.class),
                        rs.getString("consumer_type"),
                        rs.getString("consumer_plan"),
                        rs.getString("consumer_status")))
                .stream().findFirst();
    }

    public int deactivate(String apiKey) {
        return jdbc.update("""
                update cryptolink_api_keys
                set status = 'DISABLED'
                where api_key = ?
                  and status <> 'DISABLED'
                """,
                apiKey);
    }

    private static String normalizePlan(String plan) {
        if (plan == null || plan.isBlank()) {
            throw new IllegalArgumentException(
                    "CryptoLink plan cannot be blank");
        }

        String normalized = plan.trim().toUpperCase(Locale.ROOT);

        if (!ALLOWED_PLANS.contains(normalized)) {
            throw new IllegalArgumentException(
                    "Unsupported CryptoLink plan: " + normalized);
        }

        return normalized;
    }

    public void moveLegacyFulfillment(
            UUID previousCredentialId,
            UUID consumerId,
            String newApiKey) {

        String sql = """
                UPDATE public.cryptolink_fulfillments
                SET api_key = ?,
                    updated_at = NOW()
                WHERE api_key = (
                    SELECT api_key
                    FROM public.cryptolink_api_keys
                    WHERE credential_id = ?
                )
                RETURNING consumer_id
                """;

        RowMapper<UUID> rowMapper = (rs, rowNum) -> rs.getObject("consumer_id", UUID.class);

        List<UUID> linkedConsumers = jdbc.query(
                sql,
                rowMapper,
                newApiKey,
                previousCredentialId);

        for (UUID linkedConsumer : linkedConsumers) {

            if (!consumerId.equals(linkedConsumer)) {
                throw new IllegalStateException(
                        "Inconsistent fulfillment association");
            }
        }
    }

    public int insertExternalConsumer(
            UUID consumerId,
            String plan) {

        String sql = """
                INSERT INTO public.cryptolink_consumers (
                    id,
                    consumer_type,
                    plan,
                    status
                )
                VALUES (?, 'EXTERNAL', ?, 'ACTIVE')
                """;

        return jdbc.update(
                sql,
                consumerId,
                plan);
    }

    private static String normalizeStatus(String status) {
        if (status == null || status.isBlank()) {
            throw new IllegalArgumentException(
                    "CryptoLink API key status cannot be blank");
        }

        String normalized = status.trim().toUpperCase(Locale.ROOT);

        if (!ALLOWED_STATUSES.contains(normalized)) {
            throw new IllegalArgumentException(
                    "Unsupported API key status: " + normalized);
        }

        return normalized;
    }

    public int revokeForRotation(
            UUID credentialId,
            UUID consumerId) {

        String sql = """
                UPDATE public.cryptolink_api_keys
                SET status = 'REVOKED',
                    revoked_at = clock_timestamp()
                WHERE credential_id = ?
                    AND consumer_id = ?
                    AND status = 'ACTIVE'
                    AND revoked_at IS NULL
                    AND (
                        expires_at IS NULL
                        OR expires_at > clock_timestamp()
                    )
                """;

        return jdbc.update(
                sql,
                credentialId,
                consumerId);
    }

    public int revokeCredential(
            UUID consumerId,
            UUID credentialId) {

        String sql = """
                UPDATE public.cryptolink_api_keys
                SET status = 'REVOKED',
                    revoked_at = clock_timestamp()
                WHERE consumer_id = ?
                  AND credential_id = ?
                  AND status = 'ACTIVE'
                  AND revoked_at IS NULL
                """;

        return jdbc.update(
                sql,
                consumerId,
                credentialId);
    }

    public int deactivateStripeCredential(String subscriptionId) {

        if (subscriptionId == null || subscriptionId.isBlank()) {
            throw new IllegalArgumentException(
                    "Stripe subscription ID cannot be blank");
        }

        return jdbc.update("""
                UPDATE cryptolink_api_keys k
                SET
                    status = 'DISABLED',
                    revoked_at = COALESCE(k.revoked_at, now())
                FROM cryptolink_fulfillments f
                LEFT JOIN cryptolink_consumers c
                    ON c.id = f.consumer_id
                WHERE f.subscription_id = ?
                  AND f.source = 'stripe'
                  AND f.api_key = k.api_key
                  AND k.status = 'ACTIVE'
                  AND k.plan IN ('BUSINESS', 'PRO')
                  AND f.plan IN ('BUSINESS', 'PRO')
                  AND (
                      (
                          k.consumer_id IS NULL
                          AND f.consumer_id IS NULL
                      )
                      OR
                      (
                          k.consumer_id = f.consumer_id
                          AND c.consumer_type IN (
                              'EXTERNAL',
                              'UNCLASSIFIED'
                          )
                          AND c.plan IN ('BUSINESS', 'PRO')
                      )
                  )
                """,
                subscriptionId.trim());
    }

    public record CredentialConsumerRow(
            UUID credentialId,
            UUID consumerId,
            String credentialPlan,
            String credentialStatus,
            OffsetDateTime expiresAt,
            OffsetDateTime revokedAt,
            String consumerType,
            String consumerPlan,
            String consumerStatus) {
    }

    public record ApiKeyRow(
            String apiKey,
            String plan,
            String status,
            OffsetDateTime expiresAt) {
    }
}