package com.evilink.crypto_link.service;

import com.evilink.crypto_link.metrics.ApiMetrics;
import com.evilink.crypto_link.history.PriceHistoryCache;
import com.evilink.crypto_link.history.PriceHistoryRepository;
import com.evilink.crypto_link.service.CoinGeckoPriceProvider.PricePoint;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.*;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.LongSupplier;
import java.util.concurrent.TimeUnit;

@Service
public class PriceService {

    private static final Logger log = LoggerFactory.getLogger(PriceService.class);

    private static final long TTL_MS = 50_000;

    private static final int LOCK_STRIPES = 32;
    private static final long DEFAULT_LOCK_WAIT_MS = 3_000;

    private final CoinGeckoPriceProvider provider;
    private final AssetPriceCache cache;
    private final ApiMetrics metrics;
    private final PriceHistoryCache historyCache;
    private final PriceHistoryRepository priceHistoryRepository;
    private final KeylessProviderCooldown cooldown = new KeylessProviderCooldown();
    private final long lockWaitMs;

    private final LongSupplier clock;

    private final ReentrantLock[] locks = new ReentrantLock[LOCK_STRIPES];

    @Autowired
    public PriceService(
            CoinGeckoPriceProvider provider,
            AssetPriceCache cache,
            ApiMetrics metrics,
            PriceHistoryCache historyCache,
            PriceHistoryRepository priceHistoryRepository) {

        this(
                provider,
                cache,
                metrics,
                historyCache,
                priceHistoryRepository,
                System::currentTimeMillis);
    }

    // Constructor for deterministic unit tests
    PriceService(
            CoinGeckoPriceProvider provider,
            AssetPriceCache cache,
            ApiMetrics metrics,
            PriceHistoryCache historyCache,
            PriceHistoryRepository priceHistoryRepository,
            LongSupplier clock) {

        this(
                provider,
                cache,
                metrics,
                historyCache,
                priceHistoryRepository,
                clock,
                DEFAULT_LOCK_WAIT_MS);
    }

    PriceService(
            CoinGeckoPriceProvider provider,
            AssetPriceCache cache,
            ApiMetrics metrics,
            PriceHistoryCache historyCache,
            PriceHistoryRepository priceHistoryRepository,
            LongSupplier clock,
            long lockWaitMs) {

        if (lockWaitMs <= 0) {

            throw new IllegalArgumentException(
                    "Lock wait must be positive");
        }

        this.provider = provider;
        this.cache = cache;
        this.metrics = metrics;
        this.historyCache = historyCache;
        this.priceHistoryRepository = priceHistoryRepository;
        this.clock = clock;
        this.lockWaitMs = lockWaitMs;

        Arrays.setAll(
                locks,
                i -> new ReentrantLock());
    }

    public Result getPrices(List<String> symbols, String fiat) {

        String normalizedFiat = normalizeFiat(fiat);

        List<String> requested = normalizeSymbols(symbols);

        long now = clock.getAsLong();

        var selected = readCache(requested, normalizedFiat);

        // 1. Fast path: all requested assets are fresh

        if (allFresh(selected, requested.size(), now)) {

            return buildResult(
                    requested,
                    selected,
                    normalizedFiat,
                    false);
        }

        // 2. Coordinate concurrent cache misses

        ReentrantLock lock = lockFor(normalizedFiat);

        boolean acquired;

        try {

            acquired = lock.tryLock(
                    lockWaitMs,
                    TimeUnit.MILLISECONDS);

        } catch (InterruptedException ex) {

            Thread.currentThread().interrupt();

            throw new IllegalStateException(
                    "Price request interrupted",
                    ex);
        }

        if (!acquired) {

            // A concurrent request may have populated
            // the cache while we were waiting.

            var fallback = readCache(
                    requested,
                    normalizedFiat);

            if (fallback.size() == requested.size()) {

                return buildResult(
                        requested,
                        fallback,
                        normalizedFiat,
                        false);
            }

            throw new IllegalStateException(
                    "Price engine temporarily busy");
        }

        try {

            // Another request may have populated the cache
            // while this request was waiting.

            now = clock.getAsLong();

            selected = readCache(
                    requested,
                    normalizedFiat);

            List<String> missing = new ArrayList<>();

            for (String symbol : requested) {

                var entry = selected.get(symbol);

                if (entry == null || !entry.isFresh(now)) {
                    missing.add(symbol);
                }
            }

            if (missing.isEmpty()) {

                return buildResult(
                        requested,
                        selected,
                        normalizedFiat,
                        false);
            }

            // Avoid unnecessary upstream requests during cooldown.

            if (cooldown.isActive(clock.getAsLong())) {

                if (selected.size() == requested.size()) {

                    return buildResult(
                            requested,
                            selected,
                            normalizedFiat,
                            false);
                }

                throw new IllegalStateException(
                        "Price provider temporarily unavailable");
            }

            // 3. Fetch only missing or expired assets

            Map<String, PricePoint> fresh;

            try {

                fresh = provider.getPricesRich(
                        missing,
                        normalizedFiat);

            } catch (RuntimeException ex) {

                cooldown.onFailure(
                        ex,
                        clock.getAsLong());

                metrics.incUpstreamError("coingecko");

                log.warn(
                        "Upstream error provider=coingecko fiat={} assets={}",
                        normalizedFiat,
                        missing.size(),
                        ex);

                // Preserve fallback when all requested
                // assets are available in cache.

                if (selected.size() == requested.size()) {

                    return buildResult(
                            requested,
                            selected,
                            normalizedFiat,
                            false);
                }

                throw ex;
            }

            // 4. Cache valid provider results independently

            long fetchedAt = clock.getAsLong();

            boolean upstreamUsed = false;

            if (fresh != null) {

                for (String symbol : missing) {

                    PricePoint point = fresh.get(symbol);

                    if (point == null || point.price == null) {
                        continue;
                    }

                    cache.put(
                            normalizedFiat,
                            symbol,
                            point,
                            fetchedAt,
                            TTL_MS);

                    selected.put(
                            symbol,
                            new AssetPriceCache.Entry(
                                    point,
                                    fetchedAt,
                                    fetchedAt + TTL_MS));

                    upstreamUsed = true;

                    persistHistory(
                            normalizedFiat,
                            symbol,
                            point,
                            fetchedAt);
                }
            }

            // Missing assets without cached data are omitted.
            // No synthetic prices or market caps are generated.

            return buildResult(
                    requested,
                    selected,
                    normalizedFiat,
                    upstreamUsed || selected.isEmpty());

        } finally {

            lock.unlock();
        }
    }

    private Map<String, AssetPriceCache.Entry> readCache(
            List<String> symbols,
            String fiat) {

        Map<String, AssetPriceCache.Entry> result = new LinkedHashMap<>();

        for (String symbol : symbols) {

            cache.get(fiat, symbol)
                    .ifPresent(entry -> result.put(symbol, entry));
        }

        return result;
    }

    private boolean allFresh(
            Map<String, AssetPriceCache.Entry> entries,
            int requestedCount,
            long now) {

        return entries.size() == requestedCount
                && entries.values()
                        .stream()
                        .allMatch(entry -> entry.isFresh(now));
    }

    private ReentrantLock lockFor(String fiat) {

        int index = Math.floorMod(
                fiat.hashCode(),
                locks.length);

        return locks[index];
    }

    private void persistHistory(
            String fiat,
            String symbol,
            PricePoint point,
            long fetchedAt) {

        try {

            boolean isNew = historyCache.add(
                    fiat,
                    symbol,
                    point.price);

            if (!isNew) {
                return;
            }

            OffsetDateTime capturedAt = OffsetDateTime.ofInstant(
                    Instant.ofEpochMilli(fetchedAt),
                    ZoneOffset.UTC);

            priceHistoryRepository.save(
                    fiat,
                    symbol,
                    point.price,
                    point.change24h,
                    point.marketCap,
                    capturedAt);

        } catch (Exception ex) {

            // Persistence failures must not invalidate
            // a successfully retrieved market price.

            log.warn(
                    "price_history save failed symbol={} : {}",
                    symbol,
                    ex.getMessage());
        }
    }

    private Result buildResult(
            List<String> requested,
            Map<String, AssetPriceCache.Entry> selected,
            String fiat,
            boolean upstreamUsed) {

        long now = clock.getAsLong();

        Map<String, PricePoint> points = new LinkedHashMap<>();

        boolean containsStale = false;

        for (String symbol : requested) {

            var entry = selected.get(symbol);

            if (entry == null) {
                continue;
            }

            points.put(symbol, entry.point());

            if (!entry.isFresh(now)) {
                containsStale = true;
            }
        }

        String source;

        if (containsStale) {

            source = "stale-cache";

        } else if (upstreamUsed) {

            source = "coingecko";

        } else {

            source = "cache";
        }

        return Result.from(
                points,
                fiat,
                source,
                now);
    }

    private static String normalizeFiat(String fiat) {

        if (fiat == null || fiat.isBlank()) {
            throw new IllegalArgumentException(
                    "Fiat is required");
        }

        return fiat.trim().toUpperCase(Locale.ROOT);
    }

    private static List<String> normalizeSymbols(
            List<String> symbols) {

        if (symbols == null) {
            throw new IllegalArgumentException(
                    "Symbols are required");
        }

        List<String> normalized = symbols.stream()
                .filter(Objects::nonNull)
                .map(String::trim)
                .filter(s -> !s.isBlank())
                .map(s -> s.toUpperCase(Locale.ROOT))
                .distinct()
                .sorted()
                .toList();

        if (normalized.isEmpty()) {
            throw new IllegalArgumentException(
                    "At least one symbol is required");
        }

        return normalized;
    }

    public static class Result {

        public final Map<String, BigDecimal> prices;
        public final Map<String, BigDecimal> change24h;
        public final Map<String, BigDecimal> marketCap;

        public final String fiat;
        public final String source;
        public final String ts;

        private Result(
                Map<String, BigDecimal> prices,
                Map<String, BigDecimal> change24h,
                Map<String, BigDecimal> marketCap,
                String fiat,
                String source,
                String ts) {

            this.prices = prices;
            this.change24h = change24h;
            this.marketCap = marketCap;
            this.fiat = fiat;
            this.source = source;
            this.ts = ts;
        }

        static Result from(
                Map<String, PricePoint> points,
                String fiat,
                String source,
                long responseAtMs) {

            Map<String, BigDecimal> prices = new LinkedHashMap<>();

            Map<String, BigDecimal> change24h = new LinkedHashMap<>();

            Map<String, BigDecimal> marketCap = new LinkedHashMap<>();

            points.forEach((symbol, point) -> {

                prices.put(symbol, point.price);

                if (point.change24h != null) {
                    change24h.put(symbol, point.change24h);
                }

                if (point.marketCap != null) {
                    marketCap.put(symbol, point.marketCap);
                }
            });

            String ts = OffsetDateTime.ofInstant(
                    Instant.ofEpochMilli(responseAtMs),
                    ZoneOffset.UTC).toString();

            return new Result(
                    prices,
                    change24h,
                    marketCap,
                    fiat,
                    source,
                    ts);
        }
    }
}