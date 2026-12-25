package com.evilink.crypto_link.service;

import com.evilink.crypto_link.history.PriceHistoryCache;
import com.evilink.crypto_link.history.PriceHistoryRepository;
import com.evilink.crypto_link.metrics.ApiMetrics;
import com.evilink.crypto_link.service.CoinGeckoPriceProvider.PricePoint;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.ResourceAccessException;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class PriceServiceTest {

    private final CoinGeckoPriceProvider provider = mock(CoinGeckoPriceProvider.class);

    private final ApiMetrics metrics = mock(ApiMetrics.class);

    private final PriceHistoryCache historyCache = mock(PriceHistoryCache.class);

    private final PriceHistoryRepository repository = mock(PriceHistoryRepository.class);

    private final AssetPriceCache cache = new AssetPriceCache();

    private final AtomicLong now = new AtomicLong(1_800_000_000_000L);

    private final PriceService service = new PriceService(
            provider,
            cache,
            metrics,
            historyCache,
            repository,
            now::get);

    private static final PricePoint BTC = point("47331.00");

    private static final PricePoint ETH = point("1431.30");

    private static final PricePoint SOL = point("59.77");

    private static PricePoint point(String price) {

        return new PricePoint(
                new BigDecimal(price),
                new BigDecimal("1.25"),
                new BigDecimal("100000000"));
    }

    private PriceService.Result request(String... symbols) {

        return service.getPrices(
                List.of(symbols),
                "USD");
    }

    @Test
    void shouldReuseCachedAssetsAcrossDifferentRequests() {

        when(provider.getPricesRich(
                List.of("BTC", "ETH"), "USD"))
                .thenReturn(Map.of(
                        "BTC", BTC,
                        "ETH", ETH));

        var first = request("BTC", "ETH");

        var second = request("btc");

        var third = request("eth");

        assertEquals("coingecko", first.source);
        assertEquals("cache", second.source);
        assertEquals("cache", third.source);

        assertEquals(BTC.price, second.prices.get("BTC"));
        assertEquals(ETH.price, third.prices.get("ETH"));

        verify(provider, times(1))
                .getPricesRich(
                        List.of("BTC", "ETH"), "USD");

        verifyNoMoreInteractions(provider);
    }

    @Test
    void shouldFetchOnlyMissingAssets() {

        when(provider.getPricesRich(
                List.of("BTC", "ETH"), "USD"))
                .thenReturn(Map.of(
                        "BTC", BTC,
                        "ETH", ETH));

        when(provider.getPricesRich(
                List.of("SOL"), "USD"))
                .thenReturn(Map.of("SOL", SOL));

        request("BTC", "ETH");

        var result = request(
                "btc", "ETH", "SOL", "BTC");

        assertEquals(3, result.prices.size());
        assertEquals("coingecko", result.source);

        verify(provider).getPricesRich(
                List.of("BTC", "ETH"), "USD");

        verify(provider).getPricesRich(
                List.of("SOL"), "USD");

        verifyNoMoreInteractions(provider);
    }

    @Test
    void shouldSuppressProviderCallsUntilCooldownExpires() {

        PricePoint updated = point("47400.00");

        when(provider.getPricesRich(
                List.of("BTC"), "USD"))
                .thenReturn(Map.of("BTC", BTC))
                .thenThrow(new ResourceAccessException(
                        "Connection timeout"))
                .thenReturn(Map.of("BTC", updated));

        request("BTC");

        now.addAndGet(50_001);

        // First failure activates cooldown.

        var first = request("BTC");

        assertEquals("stale-cache", first.source);

        // Subsequent requests must not contact CoinGecko.

        for (int i = 0; i < 5; i++) {

            var result = request("BTC");

            assertEquals("stale-cache", result.source);

            assertEquals(
                    BTC.price,
                    result.prices.get("BTC"));
        }

        verify(provider, times(2))
                .getPricesRich(List.of("BTC"), "USD");

        // Provider is shared across fiat currencies.
        // Without cached EUR data, the request fails
        // without contacting CoinGecko.

        assertThrows(
                IllegalStateException.class,
                () -> service.getPrices(
                        List.of("BTC"), "EUR"));

        verify(provider, never())
                .getPricesRich(List.of("BTC"), "EUR");

        now.addAndGet(30_000);

        var recovered = request("BTC");

        assertEquals("coingecko", recovered.source);

        assertEquals(
                updated.price,
                recovered.prices.get("BTC"));

        verify(provider, times(3))
                .getPricesRich(List.of("BTC"), "USD");

        verify(metrics, times(1))
                .incUpstreamError("coingecko");
    }

    @Test
    void shouldRespectProviderRetryAfter() {

        HttpHeaders headers = new HttpHeaders();

        headers.set(
                HttpHeaders.RETRY_AFTER,
                "90");

        var rateLimit = HttpClientErrorException.create(
                HttpStatus.TOO_MANY_REQUESTS,
                "Too Many Requests",
                headers,
                new byte[0],
                StandardCharsets.UTF_8);

        when(provider.getPricesRich(
                List.of("BTC"), "USD"))
                .thenThrow(rateLimit)
                .thenReturn(Map.of("BTC", BTC));

        assertThrows(
                HttpClientErrorException.class,
                () -> request("BTC"));

        now.addAndGet(89_999);

        assertThrows(
                IllegalStateException.class,
                () -> request("BTC"));

        verify(provider, times(1))
                .getPricesRich(List.of("BTC"), "USD");

        now.addAndGet(1);

        var recovered = request("BTC");

        assertEquals(
                "coingecko",
                recovered.source);

        verify(provider, times(2))
                .getPricesRich(List.of("BTC"), "USD");
    }

    @Test
    void shouldNotActivateCooldownForInvalidSymbol() {

        when(provider.getPricesRich(
                List.of("UNKNOWN"), "USD"))
                .thenThrow(new IllegalArgumentException(
                        "Missing coingecko_id"));

        when(provider.getPricesRich(
                List.of("BTC"), "USD"))
                .thenReturn(Map.of("BTC", BTC));

        assertThrows(
                IllegalArgumentException.class,
                () -> request("UNKNOWN"));

        var result = request("BTC");

        assertEquals(
                "coingecko",
                result.source);

        assertEquals(
                BTC.price,
                result.prices.get("BTC"));

        verify(provider).getPricesRich(
                List.of("BTC"), "USD");
    }

    @Test
    void shouldRefreshExpiredAssetsWithoutDuplicatingHistory() {

        when(provider.getPricesRich(
                List.of("BTC"), "USD"))
                .thenReturn(Map.of("BTC", BTC));

        when(historyCache.add(
                "USD", "BTC", BTC.price))
                .thenReturn(true, false);

        request("BTC");

        now.addAndGet(50_001);

        var result = request("BTC");

        assertEquals("coingecko", result.source);

        verify(provider, times(2))
                .getPricesRich(List.of("BTC"), "USD");

        verify(repository, times(1)).save(
                eq("USD"),
                eq("BTC"),
                eq(BTC.price),
                eq(BTC.change24h),
                eq(BTC.marketCap),
                any(OffsetDateTime.class));
    }

    @Test
    void shouldBoundLockWaitUnderContention()
            throws Exception {

        PriceService boundedService = new PriceService(
                provider,
                cache,
                metrics,
                historyCache,
                repository,
                now::get,
                25);

        // Prepare cached ETH data.

        when(provider.getPricesRich(
                List.of("ETH"), "USD"))
                .thenReturn(Map.of("ETH", ETH));

        boundedService.getPrices(
                List.of("ETH"),
                "USD");

        now.addAndGet(50_001);

        CountDownLatch entered = new CountDownLatch(1);

        CountDownLatch release = new CountDownLatch(1);

        // Simulate a slow upstream request holding the lock.

        when(provider.getPricesRich(
                List.of("BTC"), "USD"))
                .thenAnswer(invocation -> {

                    entered.countDown();

                    if (!release.await(
                            10, TimeUnit.SECONDS)) {

                        throw new IllegalStateException(
                                "Test synchronization timeout");
                    }

                    return Map.of("BTC", BTC);
                });

        ExecutorService executor = Executors.newSingleThreadExecutor();

        try {

            var pending = executor.submit(
                    () -> boundedService.getPrices(
                            List.of("BTC"),
                            "USD"));

            assertTrue(
                    entered.await(
                            10, TimeUnit.SECONDS));

            // Lock is occupied, but ETH has stale backup.

            var fallback = boundedService.getPrices(
                    List.of("ETH"),
                    "USD");

            assertEquals(
                    "stale-cache",
                    fallback.source);

            assertEquals(
                    ETH.price,
                    fallback.prices.get("ETH"));

            // SOL has no backup.

            var exception = assertThrows(
                    IllegalStateException.class,
                    () -> boundedService.getPrices(
                            List.of("SOL"),
                            "USD"));

            assertEquals(
                    "Price engine temporarily busy",
                    exception.getMessage());

            verify(provider, times(1))
                    .getPricesRich(
                            List.of("ETH"), "USD");

            verify(provider, never())
                    .getPricesRich(
                            List.of("SOL"), "USD");

            verifyNoInteractions(metrics);

            release.countDown();

            var completed = pending.get(
                    10,
                    TimeUnit.SECONDS);

            assertEquals(
                    BTC.price,
                    completed.prices.get("BTC"));

        } finally {

            release.countDown();

            executor.shutdownNow();
        }
    }

    @Test
    void shouldFallbackToStaleCacheWhenProviderFails() {

        when(provider.getPricesRich(
                List.of("BTC"), "USD"))
                .thenReturn(Map.of("BTC", BTC))
                .thenThrow(new IllegalStateException(
                        "Provider unavailable"));

        request("BTC");

        now.addAndGet(50_001);

        var result = request("BTC");

        assertEquals("stale-cache", result.source);
        assertEquals(BTC.price, result.prices.get("BTC"));

        verify(metrics).incUpstreamError("coingecko");

        verify(historyCache, times(1))
                .add("USD", "BTC", BTC.price);
    }

    @Test
    void shouldPropagateFailureWithoutCompleteFallback() {

        when(provider.getPricesRich(
                List.of("BTC"), "USD"))
                .thenReturn(Map.of("BTC", BTC));

        when(provider.getPricesRich(
                List.of("ETH"), "USD"))
                .thenThrow(new IllegalStateException(
                        "Provider unavailable"));

        request("BTC");

        assertThrows(
                IllegalStateException.class,
                () -> request("BTC", "ETH"));

        verify(metrics).incUpstreamError("coingecko");
    }

    @Test
    void shouldHandlePartialProviderResponses() {

        when(provider.getPricesRich(
                List.of("BTC"), "USD"))
                .thenReturn(Map.of("BTC", BTC));

        request("BTC");

        now.addAndGet(50_001);

        when(provider.getPricesRich(
                List.of("BTC", "ETH", "SOL"), "USD"))
                .thenReturn(Map.of("ETH", ETH));

        var result = request("BTC", "ETH", "SOL");

        assertEquals("stale-cache", result.source);
        assertEquals(2, result.prices.size());

        assertEquals(BTC.price, result.prices.get("BTC"));
        assertEquals(ETH.price, result.prices.get("ETH"));

        assertFalse(result.prices.containsKey("SOL"));
        assertTrue(cache.get("USD", "SOL").isEmpty());
    }

    @Test
    void shouldPreserveMicropriceAndMissingRichFields() {

        BigDecimal microprice = new BigDecimal("0.000008390");

        PricePoint micro = new PricePoint(microprice, null, null);

        when(provider.getPricesRich(
                List.of("MICRO"), "USD"))
                .thenReturn(Map.of("MICRO", micro));

        var result = request("MICRO");

        assertEquals(
                microprice,
                result.prices.get("MICRO"));

        assertFalse(
                result.marketCap.containsKey("MICRO"));

        assertFalse(
                result.change24h.containsKey("MICRO"));

        var cached = request("MICRO");

        assertEquals(
                microprice,
                cached.prices.get("MICRO"));

        assertEquals("cache", cached.source);
    }

    @Test
    void shouldServePriceWhenHistoryPersistenceFails() {

        when(provider.getPricesRich(
                List.of("BTC"), "USD"))
                .thenReturn(Map.of("BTC", BTC));

        when(historyCache.add(
                "USD", "BTC", BTC.price))
                .thenReturn(true);

        doThrow(new IllegalStateException(
                "Database unavailable"))
                .when(repository)
                .save(
                        eq("USD"),
                        eq("BTC"),
                        eq(BTC.price),
                        eq(BTC.change24h),
                        eq(BTC.marketCap),
                        any(OffsetDateTime.class));

        var result = request("BTC");

        assertEquals("coingecko", result.source);
        assertEquals(BTC.price, result.prices.get("BTC"));

        assertTrue(cache.get("USD", "BTC").isPresent());

        verifyNoInteractions(metrics);
    }

    @Test
    void shouldAvoidDuplicateProviderFetchesUnderConcurrency()
            throws Exception {

        CountDownLatch entered = new CountDownLatch(1);

        CountDownLatch release = new CountDownLatch(1);

        CountDownLatch secondStarted = new CountDownLatch(1);

        when(provider.getPricesRich(
                List.of("BTC", "ETH"), "USD"))
                .thenAnswer(invocation -> {

                    entered.countDown();

                    if (!release.await(10, TimeUnit.SECONDS)) {
                        throw new IllegalStateException(
                                "Test synchronization timeout");
                    }

                    return Map.of(
                            "BTC", BTC,
                            "ETH", ETH);
                });

        when(provider.getPricesRich(
                List.of("SOL"), "USD"))
                .thenReturn(Map.of("SOL", SOL));

        ExecutorService executor = Executors.newFixedThreadPool(2);

        try {

            var first = executor.submit(
                    () -> request("BTC", "ETH"));

            assertTrue(
                    entered.await(10, TimeUnit.SECONDS));

            var second = executor.submit(() -> {

                secondStarted.countDown();

                return request("ETH", "SOL");
            });

            assertTrue(
                    secondStarted.await(
                            10, TimeUnit.SECONDS));

            release.countDown();

            assertEquals(
                    2,
                    first.get(10, TimeUnit.SECONDS).prices.size());

            var result = second.get(10, TimeUnit.SECONDS);

            assertEquals(2, result.prices.size());
            assertEquals(ETH.price, result.prices.get("ETH"));
            assertEquals(SOL.price, result.prices.get("SOL"));

            verify(provider).getPricesRich(
                    List.of("BTC", "ETH"), "USD");

            verify(provider).getPricesRich(
                    List.of("SOL"), "USD");

            verifyNoMoreInteractions(provider);

        } finally {

            release.countDown();

            executor.shutdownNow();
        }
    }
}