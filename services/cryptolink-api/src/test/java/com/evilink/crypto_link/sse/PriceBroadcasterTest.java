package com.evilink.crypto_link.sse;

import com.evilink.crypto_link.security.ApiKeyStore;

import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.web.server.ResponseStatusException;
import com.evilink.crypto_link.security.ConsumerContext;
import com.evilink.crypto_link.security.ConsumerContextService;
import com.evilink.crypto_link.security.ConsumerType;
import com.evilink.crypto_link.security.EntitlementService;
import com.evilink.crypto_link.security.LegacyAuthenticationService;

import java.util.UUID;

import java.util.List;
import java.util.Optional;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class PriceBroadcasterTest {

    private static final String KEY = "cl_test";

    private final LegacyAuthenticationService authentication = mock(LegacyAuthenticationService.class);

    private final PriceBroadcaster broadcaster = new PriceBroadcaster(authentication);

    private final UUID consumerId = UUID.randomUUID();

    private final UUID credentialId = UUID.randomUUID();

    private Optional<LegacyAuthenticationService.Access> access(
            ApiKeyStore.Plan plan) {

        var context = Optional.of(
                new ConsumerContext(
                        consumerId,
                        credentialId,
                        ConsumerType.EXTERNAL,
                        plan,
                        null));

        var legacyAccess = new ConsumerContextService.LegacyAccess(
                plan,
                context);

        return new EntitlementService()
                .resolveLegacy(legacyAccess)
                .map(limits -> new LegacyAuthenticationService.Access(
                        plan,
                        limits,
                        context));
    }

    @Test
    void shouldRejectInvalidCredential() {

        when(authentication.resolve(KEY))
                .thenReturn(Optional.empty());

        var exception = assertThrows(
                ResponseStatusException.class,
                () -> broadcaster.subscribe(
                        KEY, List.of("BTC"), "USD"));

        assertEquals(
                401,
                exception.getStatusCode().value());

        assertEquals(0, broadcaster.activeConnections());
    }

    @Test
    void shouldRejectFreePlan()
            throws Exception {

        when(authentication.resolve(KEY))
                .thenReturn(
                        access(ApiKeyStore.Plan.FREE));

        var exception = assertThrows(
                PriceBroadcaster.TooManyConnectionsException.class,
                () -> broadcaster.subscribe(
                        KEY, List.of("BTC"), "USD"));

        assertEquals(0, exception.max);

        assertEquals(0, broadcaster.activeConnections());
    }

    @Test
    void shouldEnforceConnectionLimit()
            throws Exception {

        when(authentication.resolve(KEY))
                .thenReturn(
                        access(ApiKeyStore.Plan.BUSINESS));

        for (int i = 0; i < 5; i++) {

            broadcaster.subscribe(
                    KEY, List.of("BTC"), "USD");
        }

        assertEquals(5, broadcaster.activeConnections());

        assertThrows(
                PriceBroadcaster.TooManyConnectionsException.class,
                () -> broadcaster.subscribe(
                        KEY, List.of("ETH"), "USD"));

        assertEquals(5, broadcaster.activeConnections());
    }

    @Test
    void shouldCloseRevokedCredentialConnections()
            throws Exception {

        when(authentication.resolve(KEY))
                .thenReturn(
                        access(ApiKeyStore.Plan.PRO),
                        Optional.empty());

        broadcaster.subscribe(
                KEY, List.of("BTC"), "USD");

        assertEquals(1, broadcaster.activeConnections());

        broadcaster.broadcastPing();

        assertEquals(0, broadcaster.activeConnections());

        assertTrue(
                broadcaster.snapshotRequested().isEmpty());
    }

    @Test
    void shouldCloseConnectionAfterSymbolLimitDowngrade()
            throws Exception {

        when(authentication.resolve(KEY))
                .thenReturn(
                        access(ApiKeyStore.Plan.PRO),
                        access(ApiKeyStore.Plan.BUSINESS));

        List<String> symbols = IntStream.range(0, 16)
                .mapToObj(i -> "TEST" + i)
                .toList();

        broadcaster.subscribe(KEY, symbols, "USD");

        assertEquals(1, broadcaster.activeConnections());

        broadcaster.broadcastPing();

        assertEquals(0, broadcaster.activeConnections());
    }

    @Test
    void shouldFailClosedWhenDatabaseIsUnavailable()
            throws Exception {

        when(authentication.resolve(KEY))
                .thenReturn(
                        access(ApiKeyStore.Plan.PRO))
                .thenThrow(
                        new DataAccessResourceFailureException(
                                "Database unavailable"));

        broadcaster.subscribe(
                KEY, List.of("BTC"), "USD");

        assertEquals(1, broadcaster.activeConnections());

        broadcaster.broadcastPing();

        assertEquals(0, broadcaster.activeConnections());
    }
}