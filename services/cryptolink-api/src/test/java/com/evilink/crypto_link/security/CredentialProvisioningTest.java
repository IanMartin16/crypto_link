package com.evilink.crypto_link.security;

import com.evilink.crypto_link.persistence.ApiKeyRepository;

import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class CredentialProvisioningTest {

    private final ApiKeyRepository repository =
            mock(ApiKeyRepository.class);

    private final CredentialLifecycleService service =
            new CredentialLifecycleService(repository);

    @Test
    void shouldCreateConsumerAndCredential() {

        when(repository.insertExternalConsumer(
                any(UUID.class),
                eq("FREE")
        )).thenReturn(1);

        when(repository.insertCredential(
                anyString(),
                any(UUID.class),
                any(UUID.class),
                eq("FREE"),
                isNull()
        )).thenReturn(1);

        var issued = service.createExternal(
                ApiKeyStore.Plan.FREE,
                null
        );

        assertNotNull(issued.consumerId());
        assertNotNull(issued.credentialId());

        assertNotEquals(
                issued.consumerId(),
                issued.credentialId()
        );

        assertEquals(35, issued.apiKey().length());
        assertNull(issued.expiresAt());

        var order = inOrder(repository);

        order.verify(repository)
                .insertExternalConsumer(
                        issued.consumerId(),
                        "FREE"
                );

        order.verify(repository)
                .insertCredential(
                        issued.apiKey(),
                        issued.credentialId(),
                        issued.consumerId(),
                        "FREE",
                        null
                );
    }

    @Test
    void shouldPreserveCredentialExpiration() {

        OffsetDateTime expiration =
                OffsetDateTime.now().plusDays(30);

        when(repository.insertExternalConsumer(
                any(UUID.class),
                eq("PRO")
        )).thenReturn(1);

        when(repository.insertCredential(
                anyString(),
                any(UUID.class),
                any(UUID.class),
                eq("PRO"),
                eq(expiration)
        )).thenReturn(1);

        var issued = service.createExternal(
                ApiKeyStore.Plan.PRO,
                expiration
        );

        assertEquals(
                expiration.toInstant(),
                issued.expiresAt()
        );

        verify(repository).insertCredential(
                issued.apiKey(),
                issued.credentialId(),
                issued.consumerId(),
                "PRO",
                expiration
        );
    }

    @Test
    void shouldRejectMissingPlan() {

        assertThrows(
                IllegalArgumentException.class,
                () -> service.createExternal(null, null)
        );

        verifyNoInteractions(repository);
    }

    @Test
    void shouldRejectPastExpiration() {

        assertThrows(
                IllegalArgumentException.class,
                () -> service.createExternal(
                        ApiKeyStore.Plan.FREE,
                        OffsetDateTime.now().minusDays(1)
                )
        );

        verifyNoInteractions(repository);
    }

    @Test
    void shouldAbortWhenConsumerInsertionFails() {

        when(repository.insertExternalConsumer(
                any(UUID.class),
                eq("FREE")
        )).thenReturn(0);

        assertThrows(
                IllegalStateException.class,
                () -> service.createExternal(
                        ApiKeyStore.Plan.FREE,
                        null
                )
        );

        verify(repository, never())
                .insertCredential(
                        any(), any(), any(),
                        any(), any()
                );
    }

    @Test
    void shouldAbortWhenCredentialInsertionFails() {

        when(repository.insertExternalConsumer(
                any(UUID.class),
                eq("FREE")
        )).thenReturn(1);

        when(repository.insertCredential(
                anyString(),
                any(UUID.class),
                any(UUID.class),
                eq("FREE"),
                isNull()
        )).thenReturn(0);

        assertThrows(
                IllegalStateException.class,
                () -> service.createExternal(
                        ApiKeyStore.Plan.FREE,
                        null
                )
        );
    }

    @Test
    void shouldRevokeCredential() {

        UUID consumerId = UUID.randomUUID();
        UUID credentialId = UUID.randomUUID();

        when(repository.revokeCredential(
                consumerId,
                credentialId
        )).thenReturn(1);

        assertTrue(
                service.revoke(
                        consumerId,
                        credentialId
                )
        );

        verify(repository).revokeCredential(
                consumerId,
                credentialId
        );
    }

    @Test
    void shouldHandleRepeatedRevocation() {

        UUID consumerId = UUID.randomUUID();
        UUID credentialId = UUID.randomUUID();

        when(repository.revokeCredential(
                consumerId,
                credentialId
        )).thenReturn(1, 0);

        assertTrue(
                service.revoke(
                        consumerId,
                        credentialId
                )
        );

        assertFalse(
                service.revoke(
                        consumerId,
                        credentialId
                )
        );

        verify(repository, times(2))
                .revokeCredential(
                        consumerId,
                        credentialId
                );
    }

    @Test
    void shouldRejectInvalidRevocationIdentity() {

        assertThrows(
                IllegalArgumentException.class,
                () -> service.revoke(
                        null,
                        UUID.randomUUID()
                )
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> service.revoke(
                        UUID.randomUUID(),
                        null
                )
        );

        verifyNoInteractions(repository);
    }
}