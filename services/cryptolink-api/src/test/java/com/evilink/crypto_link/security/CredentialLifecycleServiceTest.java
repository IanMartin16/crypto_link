package com.evilink.crypto_link.security;

import com.evilink.crypto_link.persistence.ApiKeyRepository;
import com.evilink.crypto_link.persistence.ApiKeyRepository.CredentialConsumerRow;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class CredentialLifecycleServiceTest {

    private final ApiKeyRepository repository =
            mock(ApiKeyRepository.class);

    private final CredentialLifecycleService service =
            new CredentialLifecycleService(repository);

    private final UUID consumerId =
            UUID.randomUUID();

    private final UUID credentialId =
            UUID.randomUUID();

    private final OffsetDateTime expiration =
            OffsetDateTime.now().plusDays(30);

    @BeforeEach
    void setUp() {

        when(repository.findByHashForUpdate(
                any(byte[].class)
        )).thenReturn(
                Optional.of(activeRow())
        );

        when(repository.revokeForRotation(
                credentialId, consumerId
        )).thenReturn(1);

        when(repository.insertCredential(
                anyString(),
                any(UUID.class),
                eq(consumerId),
                eq("PRO"),
                eq(expiration)
        )).thenReturn(1);
    }

    @Test
    void shouldPreserveConsumerAndExpiration() {

        var issued = service.rotate("cl_old_test")
                .orElseThrow();

        assertEquals(
                consumerId,
                issued.consumerId()
        );

        assertNotEquals(
                credentialId,
                issued.credentialId()
        );

        assertEquals(
                expiration.toInstant(),
                issued.expiresAt()
        );

        assertEquals(35, issued.apiKey().length());

        var order = inOrder(repository);

        order.verify(repository)
                .findByHashForUpdate(
                        any(byte[].class)
                );

        order.verify(repository)
                .revokeForRotation(
                        credentialId,
                        consumerId
                );

        order.verify(repository)
                .insertCredential(
                        issued.apiKey(),
                        issued.credentialId(),
                        consumerId,
                        "PRO",
                        expiration
                );

        order.verify(repository)
                .moveLegacyFulfillment(
                        credentialId,
                        consumerId,
                        issued.apiKey()
                );
    }

    @Test
    void shouldRejectMissingCredential() {

        when(repository.findByHashForUpdate(
                any(byte[].class)
        )).thenReturn(Optional.empty());

        assertTrue(
                service.rotate("cl_unknown").isEmpty()
        );

        verify(repository, never())
                .revokeForRotation(any(), any());
    }

    @Test
    void shouldRejectPendingReviewConsumer() {

        var row = new CredentialConsumerRow(
                credentialId,
                consumerId,
                "PRO",
                "ACTIVE",
                expiration,
                null,
                "UNCLASSIFIED",
                "PRO",
                "PENDING_REVIEW"
        );

        when(repository.findByHashForUpdate(
                any(byte[].class)
        )).thenReturn(Optional.of(row));

        assertTrue(
                service.rotate("cl_test").isEmpty()
        );

        verify(repository, never())
                .revokeForRotation(any(), any());
    }

    @Test
    void shouldAbortWhenRevocationFails() {

        when(repository.revokeForRotation(
                credentialId,
                consumerId
        )).thenReturn(0);

        assertThrows(
                IllegalStateException.class,
                () -> service.rotate("cl_test")
        );

        verify(repository, never())
                .insertCredential(
                        any(), any(), any(), any(), any()
                );
    }

    @Test
    void shouldAbortWhenInsertionFails() {

        when(repository.insertCredential(
                anyString(),
                any(UUID.class),
                eq(consumerId),
                eq("PRO"),
                eq(expiration)
        )).thenReturn(0);

        assertThrows(
                IllegalStateException.class,
                () -> service.rotate("cl_test")
        );

        verify(repository, never())
                .moveLegacyFulfillment(
                        any(), any(), any()
                );
    }

    @Test
    void shouldPropagateFulfillmentFailure() {

        doThrow(new IllegalStateException(
                "Inconsistent fulfillment association"
        )).when(repository)
                .moveLegacyFulfillment(
                        any(), any(), any()
                );

        assertThrows(
                IllegalStateException.class,
                () -> service.rotate("cl_test")
        );
    }

    @Test
    void shouldNotExposeSecretInToString() {

        var issued = service.rotate("cl_test")
                .orElseThrow();

        assertFalse(
                issued.toString()
                        .contains(issued.apiKey())
        );

        assertTrue(
                issued.toString()
                        .contains("REDACTED")
        );
    }

    private CredentialConsumerRow activeRow() {

        return new CredentialConsumerRow(
                credentialId,
                consumerId,
                "PRO",
                "ACTIVE",
                expiration,
                null,
                "EXTERNAL",
                "PRO",
                "ACTIVE"
        );
    }
}