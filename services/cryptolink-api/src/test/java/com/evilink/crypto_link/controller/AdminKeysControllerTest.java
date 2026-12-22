package com.evilink.crypto_link.controller;

import com.evilink.crypto_link.security.ApiKeyStore;
import com.evilink.crypto_link.security.CredentialLifecycleService;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.UUID;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class AdminKeysControllerTest {

    private CredentialLifecycleService lifecycle;
    private MockMvc mvc;

    private static final String ADMIN = "admin-test-only";
    private static final String MASTER = "master-test-only";

    private final UUID consumerId = UUID.randomUUID();
    private final UUID credentialId = UUID.randomUUID();

    @BeforeEach
    void setUp() {

        lifecycle = mock(CredentialLifecycleService.class);

        AdminKeysController controller =
                new AdminKeysController(lifecycle);

        ReflectionTestUtils.setField(
                controller, "adminSecret", ADMIN
        );

        ReflectionTestUtils.setField(
                controller, "masterAdminKey", MASTER
        );

        mvc = MockMvcBuilders
                .standaloneSetup(controller)
                .build();
    }

    @Test
    void shouldCreateExternalCredential() throws Exception {

        var issued =
                new CredentialLifecycleService.IssuedCredential(
                        consumerId,
                        credentialId,
                        "cl_example_test_only",
                        null
                );

        when(lifecycle.createExternal(
                ApiKeyStore.Plan.FREE, null
        )).thenReturn(issued);

        mvc.perform(post("/admin/v1/credentials")
                .header("x-admin-secret", ADMIN)
                .header("x-master-admin", MASTER))
                .andExpect(status().isCreated())
                .andExpect(header().string(
                        "Cache-Control", "no-store"))
                .andExpect(jsonPath("$.ok").value(true))
                .andExpect(jsonPath("$.consumerId")
                        .value(consumerId.toString()))
                .andExpect(jsonPath("$.credentialId")
                        .value(credentialId.toString()))
                .andExpect(jsonPath("$.consumerType")
                        .value("EXTERNAL"))
                .andExpect(jsonPath("$.plan").value("FREE"))
                .andExpect(jsonPath("$.apiKey")
                        .value("cl_example_test_only"));

        verify(lifecycle).createExternal(
                ApiKeyStore.Plan.FREE, null
        );
    }

    @Test
    void shouldRejectMissingMasterSecret() throws Exception {

        mvc.perform(post("/admin/v1/credentials")
                .header("x-admin-secret", ADMIN))
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(lifecycle);
    }

    @Test
    void shouldRejectInvalidAdminSecret() throws Exception {

        mvc.perform(post("/admin/v1/credentials")
                .header("x-admin-secret", "wrong-secret")
                .header("x-master-admin", MASTER))
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(lifecycle);
    }

    @Test
    void shouldRejectUnsupportedPlan() throws Exception {

        mvc.perform(post("/admin/v1/credentials")
                .header("x-admin-secret", ADMIN)
                .header("x-master-admin", MASTER)
                .param("plan", "DEVELOPER"))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(lifecycle);
    }

    @Test
    void shouldRejectInvalidExpiration() throws Exception {

        mvc.perform(post("/admin/v1/credentials")
                .header("x-admin-secret", ADMIN)
                .header("x-master-admin", MASTER)
                .param("expiresAtIso", "invalid-date"))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(lifecycle);
    }

    @Test
    void shouldRejectPastExpiration() throws Exception {

        mvc.perform(post("/admin/v1/credentials")
                .header("x-admin-secret", ADMIN)
                .header("x-master-admin", MASTER)
                .param("expiresAtIso",
                        "2000-01-01T00:00:00Z"))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(lifecycle);
    }

    @Test
    void shouldRevokeCredentialByIds() throws Exception {

        when(lifecycle.revoke(consumerId, credentialId))
                .thenReturn(true);

        mvc.perform(post(
                "/admin/v1/consumers/{consumerId}"
                        + "/credentials/{credentialId}/revoke",
                consumerId,
                credentialId)
                .header("x-admin-secret", ADMIN)
                .header("x-master-admin", MASTER))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.revoked").value(true));

        verify(lifecycle).revoke(consumerId, credentialId);
    }

    @Test
    void shouldRejectUnknownCredential() throws Exception {

        when(lifecycle.revoke(consumerId, credentialId))
                .thenReturn(false);

        mvc.perform(post(
                "/admin/v1/consumers/{consumerId}"
                        + "/credentials/{credentialId}/revoke",
                consumerId,
                credentialId)
                .header("x-admin-secret", ADMIN)
                .header("x-master-admin", MASTER))
                .andExpect(status().isNotFound());

        verify(lifecycle).revoke(consumerId, credentialId);
    }

    @Test
    void shouldNotExposeLegacyCreationEndpoint()
            throws Exception {

        mvc.perform(post("/admin/v1/keys")
                .header("x-admin-secret", ADMIN)
                .header("x-master-admin", MASTER))
                .andExpect(status().isNotFound());

        verifyNoInteractions(lifecycle);
    }
}