package com.evilink.crypto_link.service;

import com.evilink.crypto_link.history.PriceHistoryCache;
import com.evilink.crypto_link.history.PriceHistoryRepository;
import com.evilink.crypto_link.metrics.ApiMetrics;
import com.evilink.crypto_link.service.CoinGeckoPriceProvider.PricePoint;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.IntStream;
import org.springframework.web.client.ResourceAccessException;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class PriceEngineCapacityTest {

    private final CoinGeckoPriceProvider provider = mock(CoinGeckoPriceProvider.class);

    private final ApiMetrics metrics = mock(ApiMetrics.class);

    private final PriceHistoryCache historyCache = mock(PriceHistoryCache.class);

    private final PriceHistoryRepository repository = mock(PriceHistoryRepository.class);

    private final AssetPriceCache cache = new AssetPriceCache();

    private final AtomicLong now = new AtomicLong(1_800_000_000_000L);

    private final AtomicInteger providerCalls = new AtomicInteger();

    private final ConcurrentHashMap<String, AtomicInteger> fetchedAssets = new ConcurrentHashMap<>();

    private final PriceService service = new PriceService(
            provider,
            cache,
            metrics,
            historyCache,
            repository,
            now::get);

    private void configureProvider() {

        when(provider.getPricesRich(
                anyList(), eq("USD")))
                .thenAnswer(invocation -> {

                    List<String> symbols = invocation.getArgument(0);

                    providerCalls.incrementAndGet();

                    // Simulate a small upstream delay

                    Thread.sleep(10);

                    Map<String, PricePoint> result = new LinkedHashMap<>();

                    for (String symbol : symbols) {

                        fetchedAssets.computeIfAbsent(
                                symbol,
                                ignored -> new AtomicInteger()).incrementAndGet();

                        result.put(
                                symbol,
                                new PricePoint(
                                        new BigDecimal("0.000008390"),
                                        new BigDecimal("2.50"),
                                        new BigDecimal("1000000")));
                    }

                    return result;
                });
    }

    private List<List<String>> createWorkload() {

        List<String> universe = IntStream
                .range(0, 300)
                .mapToObj(i -> "ASSET" + i)
                .toList();

        List<List<String>> requests = new ArrayList<>();

        for (int i = 0; i < 24; i++) {

            int size = switch (i % 3) {
                case 0 -> 25;
                case 1 -> 50;
                default -> 100;
            };

            int start = (i * 17) % 200;

            requests.add(
                    List.copyOf(
                            universe.subList(
                                    start,
                                    start + size)));
        }

        return requests;
    }

    private List<PriceService.Result> executeWorkload(
            List<List<String>> requests)
            throws Exception {

        ExecutorService executor = Executors.newFixedThreadPool(8);

        CountDownLatch start = new CountDownLatch(1);

        List<Future<PriceService.Result>> futures = new ArrayList<>();

        try {

            for (List<String> symbols : requests) {

                futures.add(
                        executor.submit(() -> {

                            if (!start.await(
                                    10, TimeUnit.SECONDS)) {

                                throw new IllegalStateException(
                                        "Workload startup timeout");
                            }

                            return service.getPrices(
                                    symbols,
                                    "USD");
                        }));
            }

            start.countDown();

            List<PriceService.Result> results = new ArrayList<>();

            for (var future : futures) {

                results.add(
                        future.get(
                                10, TimeUnit.SECONDS));
            }

            return results;

        } finally {

            start.countDown();

            executor.shutdownNow();
        }
    }

    private void validateResults(
            List<List<String>> requests,
            List<PriceService.Result> results) {

        assertEquals(
                requests.size(),
                results.size());

        for (int i = 0; i < requests.size(); i++) {

            var result = results.get(i);

            assertEquals(
                    new HashSet<>(requests.get(i)),
                    result.prices.keySet());

            assertEquals(
                    requests.get(i).size(),
                    result.change24h.size());

            assertEquals(
                    requests.get(i).size(),
                    result.marketCap.size());
        }
    }

    private void resetObservations() {

        providerCalls.set(0);

        fetchedAssets.clear();
    }

    private void printObservations(
            String scenario,
            long startedAt,
            List<List<String>> requests) {

        int requested = requests.stream()
                .mapToInt(List::size)
                .sum();

        int fetched = fetchedAssets.values()
                .stream()
                .mapToInt(AtomicInteger::get)
                .sum();

        double elapsedMs = (System.nanoTime() - startedAt)
                / 1_000_000.0;

        System.out.printf(
                "[%s] requests=%d requestedAssets=%d "
                        + "providerCalls=%d fetchedAssets=%d "
                        + "cacheEntries=%d elapsedMs=%.2f%n",
                scenario,
                requests.size(),
                requested,
                providerCalls.get(),
                fetched,
                cache.size(),
                elapsedMs);
    }

    @Test
    void shouldReuseAssetsAcrossConcurrentWorkloads()
            throws Exception {

        configureProvider();

        var requests = createWorkload();

        Set<String> uniqueAssets = new HashSet<>();

        requests.forEach(uniqueAssets::addAll);

        // PHASE 1: Cold cache

        long startedAt = System.nanoTime();

        var cold = executeWorkload(requests);

        printObservations(
                "COLD_CACHE", startedAt, requests);

        validateResults(requests, cold);

        assertEquals(
                uniqueAssets,
                fetchedAssets.keySet());

        assertTrue(
                fetchedAssets.values()
                        .stream()
                        .allMatch(count -> count.get() == 1));

        assertEquals(
                uniqueAssets.size(),
                cache.size());

        // PHASE 2: Warm cache

        resetObservations();

        startedAt = System.nanoTime();

        var warm = executeWorkload(requests);

        printObservations(
                "WARM_CACHE", startedAt, requests);

        validateResults(requests, warm);

        assertEquals(0, providerCalls.get());

        assertTrue(
                warm.stream()
                        .allMatch(result -> "cache".equals(result.source)));

        // PHASE 3: Expired cache

        resetObservations();

        now.addAndGet(50_001);

        startedAt = System.nanoTime();

        var refreshed = executeWorkload(requests);

        printObservations(
                "EXPIRED_CACHE", startedAt, requests);

        validateResults(requests, refreshed);

        assertEquals(
                uniqueAssets,
                fetchedAssets.keySet());

        assertTrue(
                fetchedAssets.values()
                        .stream()
                        .allMatch(count -> count.get() == 1));

        assertEquals(
                uniqueAssets.size(),
                cache.size());

        verifyNoInteractions(metrics);
    }

    @Test
    void shouldServeStalePricesDuringConcurrentProviderFailures()
            throws Exception {

        configureProvider();

        service.getPrices(
                List.of("BTC", "ETH"),
                "USD");

        now.addAndGet(50_001);

        resetObservations();

        doAnswer(invocation -> {

            providerCalls.incrementAndGet();

            throw new ResourceAccessException(
                    "Simulated provider outage");

        }).when(provider).getPricesRich(
                anyList(), eq("USD"));

        List<List<String>> requests = IntStream.range(0, 8)
                .mapToObj(i -> List.of("BTC", "ETH"))
                .toList();

        long startedAt = System.nanoTime();

        var results = executeWorkload(requests);

        printObservations(
                "PROVIDER_FAILURE", startedAt, requests);

        validateResults(requests, results);

        assertTrue(
                results.stream()
                        .allMatch(result -> "stale-cache"
                                .equals(result.source)));

        assertEquals(2, cache.size());
        assertEquals(1, providerCalls.get());

        verify(metrics, times(1))
                .incUpstreamError("coingecko");
    }
}