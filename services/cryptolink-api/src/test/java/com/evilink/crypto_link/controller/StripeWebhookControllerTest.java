package com.evilink.crypto_link.controller;

import com.evilink.crypto_link.service.StripeFulfillmentService;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import org.springframework.http.MediaType;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.HexFormat;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class StripeWebhookControllerTest {

    private static final String SECRET =
        "whsec_integration_test_only";

    private static final String EVENT_ID =
        "evt_webhook_test";

    private static final String SESSION_ID =
        "cs_webhook_test";

    private static final String ENDPOINT =
        "/stripe/webhook";

    private StripeFulfillmentService fulfillment;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {

        fulfillment = mock(
            StripeFulfillmentService.class
        );

        StripeWebhookController controller =
            new StripeWebhookController(fulfillment);

        ReflectionTestUtils.setField(
            controller, "webhookSecret", SECRET
        );

        ReflectionTestUtils.setField(
            controller, "stripeMode", "TEST"
        );

        mvc = MockMvcBuilders
            .standaloneSetup(controller)
            .build();
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "checkout.session.completed",
        "checkout.session.async_payment_succeeded"
    })
    void shouldAcceptValidSignedCheckout(
        String eventType
    ) throws Exception {

        boolean async =
            "checkout.session.async_payment_succeeded"
                .equals(eventType);

        when(fulfillment.processCheckoutCompleted(
            EVENT_ID, SESSION_ID, async
        )).thenReturn(true);

        String body = payload(eventType, false);

        mvc.perform(
            post(ENDPOINT)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body.getBytes(StandardCharsets.UTF_8))
                .header(
                    "Stripe-Signature",
                    sign(body, now())
                )
        ).andExpect(status().isOk());

        verify(fulfillment).processCheckoutCompleted(
            EVENT_ID, SESSION_ID, async
        );
    }

    @Test
    void shouldRejectModifiedPayload() throws Exception {

        String original = payload(
            "checkout.session.completed", false
        );

        String signature = sign(original, now());

        String modified = original.replace(
            SESSION_ID,
            "cs_modified"
        );

        mvc.perform(
            post(ENDPOINT)
                .contentType(MediaType.APPLICATION_JSON)
                .content(modified)
                .header("Stripe-Signature", signature)
        ).andExpect(status().isBadRequest());

        verifyNoInteractions(fulfillment);
    }

    @Test
    void shouldRejectExpiredSignature() throws Exception {

        String body = payload(
            "checkout.session.completed", false
        );

        mvc.perform(
            post(ENDPOINT)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body)
                .header(
                    "Stripe-Signature",
                    sign(body, now() - 600)
                )
        ).andExpect(status().isBadRequest());

        verifyNoInteractions(fulfillment);
    }

    @Test
    void shouldRejectMissingSignature() throws Exception {

        String body = payload(
            "checkout.session.completed", false
        );

        mvc.perform(
            post(ENDPOINT)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body)
        ).andExpect(status().isBadRequest());

        verifyNoInteractions(fulfillment);
    }

    @Test
    void shouldRejectForeignEnvironment() throws Exception {

        String body = payload(
            "checkout.session.completed", true
        );

        mvc.perform(
            post(ENDPOINT)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body)
                .header(
                    "Stripe-Signature",
                    sign(body, now())
                )
        ).andExpect(status().isBadRequest());

        verifyNoInteractions(fulfillment);
    }

    @Test
    void shouldReturnErrorWhenFulfillmentFails()
        throws Exception {

        when(fulfillment.processCheckoutCompleted(
            EVENT_ID, SESSION_ID, false
        )).thenThrow(new IllegalStateException(
            "Simulated transaction failure"
        ));

        String body = payload(
            "checkout.session.completed", false
        );

        mvc.perform(
            post(ENDPOINT)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body)
                .header(
                    "Stripe-Signature",
                    sign(body, now())
                )
        ).andExpect(status().isInternalServerError());

        verify(fulfillment).processCheckoutCompleted(
            EVENT_ID, SESSION_ID, false
        );
    }

    @Test
    void shouldIgnoreUnsupportedEvent() throws Exception {

        String body = payload("invoice.created", false);

        mvc.perform(
            post(ENDPOINT)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body)
                .header(
                    "Stripe-Signature",
                    sign(body, now())
                )
        ).andExpect(status().isOk());

        verifyNoInteractions(fulfillment);
    }

    private String payload(
        String type,
        boolean liveMode
    ) {

        return """
            {
                "id": "%s",
                "type": "%s",
                "livemode": %s,
                "data": {
                    "object": {
                        "id": "%s"
                    }
                }
            }
            """.formatted(
                EVENT_ID,
                type,
                liveMode,
                SESSION_ID
            );
    }

    private String sign(
        String body,
        long timestamp
    ) throws Exception {

        Mac mac = Mac.getInstance("HmacSHA256");

        mac.init(new SecretKeySpec(
            SECRET.getBytes(StandardCharsets.UTF_8),
            "HmacSHA256"
        ));

        byte[] signature = mac.doFinal(
            (timestamp + "." + body)
                .getBytes(StandardCharsets.UTF_8)
        );

        return "t=" + timestamp
            + ",v1="
            + HexFormat.of().formatHex(signature);
    }

    private long now() {

        return Instant.now().getEpochSecond();
    }
}