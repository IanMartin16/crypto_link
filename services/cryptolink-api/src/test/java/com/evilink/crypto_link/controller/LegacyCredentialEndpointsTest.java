package com.evilink.crypto_link.controller;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class LegacyCredentialEndpointsTest {

    @Test
    void shouldDisableLegacyRotation() {

        var controller = new ApiKeyController();

        var response = controller.rotate("cl_test");

        assertEquals(
                503,
                response.getStatusCode().value()
        );

        assertNotNull(response.getBody());

        assertEquals(
                false,
                response.getBody().get("ok")
        );

        assertFalse(
                response.getBody().containsKey("apiKey")
        );

        assertEquals(
                "no-store",
                response.getHeaders().getCacheControl()
        );
    }

    @Test
    void shouldDisableLegacyRecovery() {

        var controller =
                new BillingSupportController();

        var response = controller.resendKey(
                new BillingSupportController.ResendReq(
                        "test@example.com"
                )
        );

        assertEquals(
                503,
                response.getStatusCode().value()
        );

        assertNotNull(response.getBody());

        assertEquals(
                false,
                response.getBody().get("ok")
        );

        assertFalse(
                response.getBody().containsKey("apiKey")
        );
    }
}