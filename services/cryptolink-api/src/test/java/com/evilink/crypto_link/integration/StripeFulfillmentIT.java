package com.evilink.crypto_link.integration;

import com.evilink.crypto_link.persistence.ApiKeyRepository;
import com.evilink.crypto_link.persistence.FulfillmentRepository;
import com.evilink.crypto_link.security.CredentialLifecycleService;
import com.evilink.crypto_link.service.SmtpEmailService;
import com.evilink.crypto_link.service.StripeFulfillmentService;

import com.stripe.model.Price;
import com.stripe.model.Subscription;
import com.stripe.model.SubscriptionItem;
import com.stripe.model.SubscriptionItemCollection;
import com.stripe.model.checkout.Session;
import com.stripe.net.RequestOptions;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@SpringJUnitConfig(IntegrationDatabaseConfig.class)
class StripeFulfillmentIT {

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ApiKeyRepository apiKeys;

    @Autowired
    private FulfillmentRepository fulfillments;

    @Autowired
    private CredentialLifecycleService lifecycle;

    @Autowired
    private PlatformTransactionManager transactionManager;

    private SmtpEmailService email;
    private StripeFulfillmentService service;

    private String subscriptionId;
    private String sessionId;
    private String customerId;

    private String eventOne;
    private String eventTwo;

    private static final String EMAIL =
        "integration@example.invalid";

    private static final String PRODUCT =
        "prod_cryptolink_it";

    private static final String PRO_PRICE =
        "price_cryptolink_pro_it";

    @BeforeEach
    void setUp() {

        subscriptionId = id("sub");
        sessionId = id("cs");
        customerId = id("cus");

        eventOne = id("evt");
        eventTwo = id("evt");

        email = mock(SmtpEmailService.class);

        service = createService(fulfillments);

        assertEquals(0L, count("cryptolink_consumers"));
        assertEquals(0L, count("cryptolink_api_keys"));
        assertEquals(0L, count("cryptolink_fulfillments"));
        assertEquals(0L, count("cryptolink_stripe_events"));
    }

    @Test
    void shouldProvisionOnlyOnceForRepeatedEvents()
        throws Exception {

        assertTrue(checkout(
            service, eventOne, "paid", false, PRODUCT
        ));

        // Same Stripe event delivered twice.

        assertTrue(checkout(
            service, eventOne, "paid", false, PRODUCT
        ));

        // Different event for the same subscription.

        assertTrue(checkout(
            service, eventTwo, "paid", false, PRODUCT
        ));

        assertSingleProvisioning();

        assertEquals(
            2L,
            count("cryptolink_stripe_events")
        );

        verify(email, times(1))
            .sendApiKey(
                eq(EMAIL),
                eq("PRO"),
                anyString()
            );
    }

    @Test
    void shouldWaitForAsyncPayment() throws Exception {

        assertTrue(checkout(
            service, eventOne, "unpaid", false, PRODUCT
        ));

        assertEquals(0L, count("cryptolink_consumers"));
        assertEquals(0L, count("cryptolink_api_keys"));
        assertEquals(0L, count("cryptolink_fulfillments"));

        verifyNoInteractions(email);

        // Later payment confirmation.

        assertTrue(checkout(
            service, eventTwo, "paid", true, PRODUCT
        ));

        assertSingleProvisioning();
    }

    @Test
    void shouldIgnoreForeignProduct() throws Exception {

        assertTrue(checkout(
            service,
            eventOne,
            "paid",
            false,
            "prod_other_product"
        ));

        assertEquals(0L, count("cryptolink_consumers"));
        assertEquals(0L, count("cryptolink_api_keys"));
        assertEquals(0L, count("cryptolink_fulfillments"));

        assertEquals(
            "IGNORED_WRONG_PRODUCT",
            eventStatus(eventOne)
        );

        verifyNoInteractions(email);
    }

    @Test
    void shouldRejectForeignEnvironment() throws Exception {

        Session session = mock(Session.class);

        // Live object against TEST configuration.

        when(session.getLivemode()).thenReturn(true);

        try (var stripe = mockStatic(Session.class)) {

            stripe.when(() ->
                Session.retrieve(
                    eq(sessionId),
                    anyMap(),
                    any(RequestOptions.class)
                )
            ).thenReturn(session);

            assertThrows(
                IllegalStateException.class,
                () -> service.processCheckoutCompleted(
                    eventOne, sessionId, false
                )
            );
        }

        assertEquals(0L, count("cryptolink_consumers"));
        assertEquals(0L, count("cryptolink_api_keys"));
        assertEquals(0L, count("cryptolink_fulfillments"));
        assertEquals(0L, count("cryptolink_stripe_events"));

        verifyNoInteractions(email);
    }

    @Test
    void shouldPreserveFulfillmentWhenEmailFails()
        throws Exception {

        doThrow(new IllegalStateException(
            "Simulated email delivery failure"
        )).when(email).sendApiKey(
            eq(EMAIL),
            eq("PRO"),
            anyString()
        );

        assertTrue(checkout(
            service, eventOne, "paid", false, PRODUCT
        ));

        assertSingleProvisioning();

        String emailStatus = jdbc.queryForObject("""
            SELECT email_status
            FROM cryptolink_fulfillments
            WHERE subscription_id = ?
            """,
            String.class,
            subscriptionId
        );

        assertEquals("FAILED", emailStatus);

        assertEquals(
            "COMPLETED",
            eventStatus(eventOne)
        );
    }

    @Test
    void shouldReconcileConcurrentSubscriptionEvents()
        throws Exception {

        FulfillmentRepository racingRepository =
            spy(fulfillments);

        CyclicBarrier barrier = new CyclicBarrier(2);
        AtomicInteger reads = new AtomicInteger();

        // Both transactions must observe that no
        // fulfillment exists before either proceeds.

        doAnswer(invocation -> {

            var result = invocation.callRealMethod();

            if (reads.getAndIncrement() < 2) {

                assertTrue(
                    ((java.util.Optional<?>) result)
                        .isEmpty()
                );

                barrier.await(15, TimeUnit.SECONDS);
            }

            return result;

        }).when(racingRepository)
            .findBySubscriptionId(subscriptionId);

        StripeFulfillmentService racingService =
            createService(racingRepository);

        var executor = Executors.newFixedThreadPool(2);

          try {

              var first = executor.submit(() ->
                  attempt(racingService, eventOne)
              );

              var second = executor.submit(() ->
                  attempt(racingService, eventTwo)
              );

              boolean firstAccepted =
                  first.get(30, TimeUnit.SECONDS);

              boolean secondAccepted =
                  second.get(30, TimeUnit.SECONDS);

              assertTrue(firstAccepted || secondAccepted);

          } finally {

              executor.shutdownNow();

              assertTrue(
                  executor.awaitTermination(
                  10, TimeUnit.SECONDS
                ),
                "Concurrent test executor did not terminate"
              );
            }

        assertSingleProvisioning();

        // Simulate Stripe redelivery after a conflict.

        assertTrue(checkout(
            service, eventOne, "paid", false, PRODUCT
        ));

        assertTrue(checkout(
            service, eventTwo, "paid", false, PRODUCT
        ));

        assertSingleProvisioning();

        assertEquals(
            2L,
            count("cryptolink_stripe_events")
        );

        verify(email, times(1))
            .sendApiKey(
                eq(EMAIL),
                eq("PRO"),
                anyString()
            );
    }

    private boolean attempt(
        StripeFulfillmentService target,
        String eventId
    ) throws Exception {

        try {

            return checkout(
                target, eventId, "paid", false, PRODUCT
            );

        } catch (IllegalStateException ex) {

            if (ex.getMessage() != null
                    && ex.getMessage().startsWith(
                        "Could not associate Stripe fulfillment"
                    )) {

                return false;
            }

            throw ex;
        }
    }

    private StripeFulfillmentService createService(
        FulfillmentRepository repository
    ) {

        var target = new StripeFulfillmentService(
            jdbc,
            apiKeys,
            email,
            repository,
            transactionManager,
            lifecycle
        );

        ReflectionTestUtils.setField(
            target, "stripeMode", "TEST"
        );

        ReflectionTestUtils.setField(
            target, "stripeSecretKey", "sk_test_placeholder"
        );

        ReflectionTestUtils.setField(
            target, "cryptoLinkProductId", PRODUCT
        );

        ReflectionTestUtils.setField(
            target, "pricePro", PRO_PRICE
        );

        ReflectionTestUtils.setField(
            target,
            "priceBusiness",
            "price_cryptolink_business_it"
        );

        return target;
    }

    private boolean checkout(
        StripeFulfillmentService target,
        String eventId,
        String paymentStatus,
        boolean async,
        String productId
    ) throws Exception {

        Session session = mock(Session.class);

        when(session.getMode())
            .thenReturn("subscription");

        when(session.getStatus())
            .thenReturn("complete");

        when(session.getPaymentStatus())
            .thenReturn(paymentStatus);

        when(session.getLivemode())
            .thenReturn(false);

        when(session.getSubscription())
            .thenReturn(subscriptionId);

        when(session.getCustomer())
            .thenReturn(customerId);

        when(session.getCustomerEmail())
            .thenReturn(EMAIL);

        Subscription subscription = mock(
            Subscription.class
        );

        when(subscription.getId())
            .thenReturn(subscriptionId);

        when(subscription.getCustomer())
            .thenReturn(customerId);

        when(subscription.getStatus())
            .thenReturn("active");

        when(subscription.getLivemode())
            .thenReturn(false);

        Price price = mock(Price.class);

        when(price.getId()).thenReturn(PRO_PRICE);
        when(price.getProduct()).thenReturn(productId);

        SubscriptionItem item =
            mock(SubscriptionItem.class);

        when(item.getPrice()).thenReturn(price);

        SubscriptionItemCollection items =
            mock(SubscriptionItemCollection.class);

        when(items.getData()).thenReturn(List.of(item));

        when(subscription.getItems()).thenReturn(items);

        try (
            var sessionApi = mockStatic(Session.class);
            var subscriptionApi = mockStatic(
                Subscription.class
            )
        ) {

            sessionApi.when(() ->
                Session.retrieve(
                    eq(sessionId),
                    anyMap(),
                    any(RequestOptions.class)
                )
            ).thenReturn(session);

            subscriptionApi.when(() ->
                Subscription.retrieve(
                    eq(subscriptionId),
                    anyMap(),
                    any(RequestOptions.class)
                )
            ).thenReturn(subscription);

            return target.processCheckoutCompleted(
                eventId, sessionId, async
            );
        }
    }

    private void assertSingleProvisioning() {

        assertEquals(1L, count("cryptolink_consumers"));
        assertEquals(1L, count("cryptolink_api_keys"));
        assertEquals(1L, count("cryptolink_fulfillments"));

        assertEquals(0L, jdbc.queryForObject("""
            SELECT COUNT(*)
            FROM cryptolink_api_keys k
            WHERE NOT EXISTS (
                SELECT 1
                FROM cryptolink_fulfillments f
                WHERE f.consumer_id = k.consumer_id
            )
            """,
            Long.class
        ).longValue());
    }

    private String eventStatus(String eventId) {

        return jdbc.queryForObject("""
            SELECT status
            FROM cryptolink_stripe_events
            WHERE event_id = ?
            """,
            String.class,
            eventId
        );
    }

    private long count(String table) {

        return jdbc.queryForObject(
            "SELECT COUNT(*) FROM " + table,
            Long.class
        );
    }

    private String id(String prefix) {

        return prefix + "_it_" +
            UUID.randomUUID()
                .toString()
                .replace("-", "");
    }

    @AfterEach
    void cleanTestRecords() {

        TransactionTemplate tx =
            new TransactionTemplate(transactionManager);

        tx.executeWithoutResult(status -> {

            List<UUID> consumers = jdbc.queryForList("""
                SELECT consumer_id
                FROM cryptolink_fulfillments
                WHERE subscription_id = ?
                """,
                UUID.class,
                subscriptionId
            );

            jdbc.update("""
                DELETE FROM cryptolink_fulfillments
                WHERE subscription_id = ?
                """,
                subscriptionId
            );

            for (UUID consumerId : consumers) {

                if (consumerId == null) {
                    continue;
                }

                jdbc.update("""
                    DELETE FROM cryptolink_api_keys
                    WHERE consumer_id = ?
                    """,
                    consumerId
                );

                jdbc.update("""
                    DELETE FROM cryptolink_consumers
                    WHERE id = ?
                    """,
                    consumerId
                );
            }

            jdbc.update("""
                DELETE FROM cryptolink_stripe_events
                WHERE event_id IN (?, ?)
                """,
                eventOne,
                eventTwo
            );
        });
    }
}