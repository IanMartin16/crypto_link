package com.evilink.crypto_link.integration;

import com.evilink.crypto_link.persistence.ApiKeyRepository;
import com.evilink.crypto_link.persistence.FulfillmentRepository;
import com.evilink.crypto_link.security.ApiKeyHasher;
import com.evilink.crypto_link.security.ApiKeyStore;
import com.evilink.crypto_link.security.CredentialLifecycleService;
import com.evilink.crypto_link.security.CredentialLifecycleService.IssuedCredential;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

@SpringJUnitConfig(IntegrationDatabaseConfig.class)
class CredentialPersistenceIT {

    @Autowired
    private CredentialLifecycleService lifecycle;

    @Autowired
    private ApiKeyRepository apiKeys;

    @Autowired
    private FulfillmentRepository fulfillments;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @ParameterizedTest
    @EnumSource(
        value = ApiKeyStore.Plan.class,
        names = {"BUSINESS", "PRO"}
    )
    @Transactional
    void shouldPersistCommercialConsumer(
        ApiKeyStore.Plan plan
    ) {

        IssuedCredential issued =
            lifecycle.createExternal(plan, null);

        Boolean valid = jdbc.queryForObject("""
            SELECT EXISTS (
                SELECT 1
                FROM cryptolink_consumers c
                JOIN cryptolink_api_keys k
                    ON k.consumer_id = c.id
                WHERE c.id = ?
                  AND k.credential_id = ?
                  AND c.consumer_type = 'EXTERNAL'
                  AND c.status = 'ACTIVE'
                  AND c.plan = ?
                  AND k.plan = c.plan
                  AND k.status = 'ACTIVE'
                  AND k.revoked_at IS NULL
            )
            """,
            Boolean.class,
            issued.consumerId(),
            issued.credentialId(),
            plan.name()
        );

        assertEquals(Boolean.TRUE, valid);

        byte[] storedHash = jdbc.queryForObject("""
            SELECT key_hash
            FROM cryptolink_api_keys
            WHERE credential_id = ?
            """,
            byte[].class,
            issued.credentialId()
        );

        assertArrayEquals(
            ApiKeyHasher.hash(issued.apiKey()),
            storedHash
        );
    }

    @Test
    @Transactional
    void shouldRotateAndPreserveSubscription() {

        IssuedCredential original =
            lifecycle.createExternal(
                ApiKeyStore.Plan.PRO, null
            );

        String subscriptionId = id("sub");

        assertTrue(attach(
            original, "PRO", subscriptionId, id("evt")
        ));

        IssuedCredential rotated =
            lifecycle.rotate(original.apiKey())
                .orElseThrow();

        assertEquals(
            original.consumerId(),
            rotated.consumerId()
        );

        assertNotEquals(
            original.credentialId(),
            rotated.credentialId()
        );

        assertTrue(isActive(rotated.credentialId()));
        assertFalse(isActive(original.credentialId()));

        Boolean association = jdbc.queryForObject("""
            SELECT EXISTS (
                SELECT 1
                FROM cryptolink_fulfillments f
                JOIN cryptolink_api_keys k
                    ON k.api_key = f.api_key
                WHERE f.subscription_id = ?
                  AND f.consumer_id = ?
                  AND k.credential_id = ?
            )
            """,
            Boolean.class,
            subscriptionId,
            rotated.consumerId(),
            rotated.credentialId()
        );

        assertEquals(Boolean.TRUE, association);
    }

    @ParameterizedTest
    @ValueSource(strings = {"DEVELOPMENT", "INTERNAL"})
    @Transactional
    void shouldProtectOperationalCredentials(
        String consumerType
    ) {

        IssuedCredential issued =
            lifecycle.createExternal(
                ApiKeyStore.Plan.PRO, null
            );

        String subscriptionId = id("sub");

        assertTrue(attach(
            issued, "PRO", subscriptionId, id("evt")
        ));

        // Simulate a legacy commercial association
        // with an operational consumer.

        jdbc.update("""
            UPDATE cryptolink_consumers
            SET consumer_type = ?
            WHERE id = ?
            """,
            consumerType,
            issued.consumerId()
        );

        assertEquals(
            0,
            apiKeys.deactivateStripeCredential(
                subscriptionId
            )
        );

        assertTrue(isActive(issued.credentialId()));
    }

    @Test
    @Transactional
    void shouldDeactivateCommercialCredential() {

        IssuedCredential issued =
            lifecycle.createExternal(
                ApiKeyStore.Plan.BUSINESS, null
            );

        String subscriptionId = id("sub");

        assertTrue(attach(
            issued, "BUSINESS", subscriptionId, id("evt")
        ));

        assertEquals(
            1,
            apiKeys.deactivateStripeCredential(
                subscriptionId
            )
        );

        assertFalse(isActive(issued.credentialId()));

        // A repeated cancellation is harmless.

        assertEquals(
            0,
            apiKeys.deactivateStripeCredential(
                subscriptionId
            )
        );
    }

    @Test
    @Transactional
    void shouldRejectDuplicateSubscription() {

        IssuedCredential first =
            lifecycle.createExternal(
                ApiKeyStore.Plan.PRO, null
            );

        IssuedCredential second =
            lifecycle.createExternal(
                ApiKeyStore.Plan.PRO, null
            );

        String subscriptionId = id("sub");

        assertTrue(attach(
            first, "PRO", subscriptionId, id("evt")
        ));

        assertFalse(attach(
            second, "PRO", subscriptionId, id("evt")
        ));

        assertEquals(1L, count("""
            SELECT COUNT(*)
            FROM cryptolink_fulfillments
            WHERE subscription_id = ?
            """,
            subscriptionId
        ));
    }

    @Test
    @Transactional
    void shouldRevokeCredentialOnlyOnce() {

        IssuedCredential issued =
            lifecycle.createExternal(
                ApiKeyStore.Plan.PRO, null
            );

        assertTrue(lifecycle.revoke(
            issued.consumerId(),
            issued.credentialId()
        ));

        assertFalse(isActive(issued.credentialId()));

        assertFalse(lifecycle.revoke(
            issued.consumerId(),
            issued.credentialId()
        ));
    }

    @Test
    void shouldRollbackEntireCommercialTransaction() {

        TransactionTemplate tx =
            new TransactionTemplate(transactionManager);

        AtomicReference<IssuedCredential> reference =
            new AtomicReference<>();

        String eventId = id("evt");
        String subscriptionId = id("sub");

        IllegalStateException failure = assertThrows(
            IllegalStateException.class,
            () -> tx.executeWithoutResult(status -> {

                jdbc.update("""
                    INSERT INTO cryptolink_stripe_events(
                        event_id, status
                    )
                    VALUES (?, 'PROCESSING')
                    """,
                    eventId
                );

                IssuedCredential issued =
                    lifecycle.createExternal(
                        ApiKeyStore.Plan.PRO, null
                    );

                reference.set(issued);

                assertTrue(attach(
                    issued, "PRO", subscriptionId, eventId
                ));

                throw new IllegalStateException(
                    "Simulated finalization failure"
                );
            })
        );

        assertEquals(
            "Simulated finalization failure",
            failure.getMessage()
        );

        IssuedCredential issued = reference.get();

        assertNotNull(issued);

        assertEquals(0L, count("""
            SELECT COUNT(*)
            FROM cryptolink_consumers
            WHERE id = ?
            """,
            issued.consumerId()
        ));

        assertEquals(0L, count("""
            SELECT COUNT(*)
            FROM cryptolink_api_keys
            WHERE credential_id = ?
            """,
            issued.credentialId()
        ));

        assertEquals(0L, count("""
            SELECT COUNT(*)
            FROM cryptolink_fulfillments
            WHERE subscription_id = ?
            """,
            subscriptionId
        ));

        assertEquals(0L, count("""
            SELECT COUNT(*)
            FROM cryptolink_stripe_events
            WHERE event_id = ?
            """,
            eventId
        ));
    }

    private boolean attach(
        IssuedCredential issued,
        String plan,
        String subscriptionId,
        String eventId
    ) {

        return fulfillments.insertStripeFulfillment(
            "integration@example.invalid",
            plan,
            issued.consumerId(),
            issued.credentialId(),
            eventId,
            id("cs"),
            id("cus"),
            subscriptionId,
            id("price"),
            id("prod"),
            "active"
        );
    }

    private boolean isActive(UUID credentialId) {

        return Boolean.TRUE.equals(
            jdbc.queryForObject("""
                SELECT EXISTS (
                    SELECT 1
                    FROM cryptolink_api_keys
                    WHERE credential_id = ?
                      AND status = 'ACTIVE'
                      AND revoked_at IS NULL
                )
                """,
                Boolean.class,
                credentialId
            )
        );
    }

    private long count(String sql, Object id) {

        return jdbc.queryForObject(
            sql,
            Long.class,
            id
        );
    }

    private String id(String prefix) {

        return prefix + "_it_" +
            UUID.randomUUID()
                .toString()
                .replace("-", "");
    }
}