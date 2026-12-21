package com.evilink.crypto_link.sse;

import com.evilink.crypto_link.security.ApiKeyStore;

import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Optional;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class PriceBroadcasterTest {

    private static final String KEY = "cl_test";

    private final ApiKeyStore store =
            mock(ApiKeyStore.class);

    private final PriceBroadcaster broadcaster =
            new PriceBroadcaster(store);

    @Test
    void shouldRejectInvalidCredential() {

        when(store.resolvePlan(KEY))
                .thenReturn(Optional.empty());

        var exception = assertThrows(
                ResponseStatusException.class,
                () -> broadcaster.subscribe(
                        KEY, List.of("BTC"), "USD"
                )
        );

        assertEquals(
                401,
                exception.getStatusCode().value()
        );

        assertEquals(0, broadcaster.activeConnections());
    }

    @Test
    void shouldRejectFreePlan()
            throws Exception {

        when(store.resolvePlan(KEY))
                .thenReturn(
                        Optional.of(ApiKeyStore.Plan.FREE)
                );

        var exception = assertThrows(
                PriceBroadcaster
                        .TooManyConnectionsException.class,
                () -> broadcaster.subscribe(
                        KEY, List.of("BTC"), "USD"
                )
        );

        assertEquals(0, exception.max);

        assertEquals(0, broadcaster.activeConnections());
    }

    @Test
    void shouldEnforceConnectionLimit()
            throws Exception {

        when(store.resolvePlan(KEY))
                .thenReturn(
                        Optional.of(ApiKeyStore.Plan.BUSINESS)
                );

        for (int i = 0; i < 5; i++) {

            broadcaster.subscribe(
                    KEY, List.of("BTC"), "USD"
            );
        }

        assertEquals(5, broadcaster.activeConnections());

        assertThrows(
                PriceBroadcaster
                        .TooManyConnectionsException.class,
                () -> broadcaster.subscribe(
                        KEY, List.of("ETH"), "USD"
                )
        );

        assertEquals(5, broadcaster.activeConnections());
    }

    @Test
    void shouldCloseRevokedCredentialConnections()
            throws Exception {

        when(store.resolvePlan(KEY))
                .thenReturn(
                        Optional.of(ApiKeyStore.Plan.PRO),
                        Optional.empty()
                );

        broadcaster.subscribe(
                KEY, List.of("BTC"), "USD"
        );

        assertEquals(1, broadcaster.activeConnections());

        broadcaster.broadcastPing();

        assertEquals(0, broadcaster.activeConnections());

        assertTrue(
                broadcaster.snapshotRequested().isEmpty()
        );
    }

    @Test
    void shouldCloseConnectionAfterSymbolLimitDowngrade()
            throws Exception {

        when(store.resolvePlan(KEY))
                .thenReturn(
                        Optional.of(ApiKeyStore.Plan.PRO),
                        Optional.of(ApiKeyStore.Plan.BUSINESS)
                );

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

        when(store.resolvePlan(KEY))
                .thenReturn(
                        Optional.of(ApiKeyStore.Plan.PRO)
                )
                .thenThrow(
                        new DataAccessResourceFailureException(
                                "Database unavailable"
                        )
                );

        broadcaster.subscribe(
                KEY, List.of("BTC"), "USD"
        );

        assertEquals(1, broadcaster.activeConnections());

        broadcaster.broadcastPing();

        assertEquals(0, broadcaster.activeConnections());
    }
}