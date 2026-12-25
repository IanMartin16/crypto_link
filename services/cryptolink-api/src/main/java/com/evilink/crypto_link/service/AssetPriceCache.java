package com.evilink.crypto_link.service;

import com.evilink.crypto_link.service.CoinGeckoPriceProvider.PricePoint;

import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;

@Component
public class AssetPriceCache {

    private static final int DEFAULT_MAX_ENTRIES = 8_192;

    private final int maxEntries;

    private final LinkedHashMap<AssetKey, Entry> entries = new LinkedHashMap<>(128, 0.75f, true);

    public AssetPriceCache() {
        this(DEFAULT_MAX_ENTRIES);
    }

    // Constructor for unit testing
    AssetPriceCache(int maxEntries) {

        if (maxEntries <= 0) {
            throw new IllegalArgumentException(
                    "Cache capacity must be positive");
        }

        this.maxEntries = maxEntries;
    }

    private record AssetKey(
            String fiat,
            String symbol) {
    }

    public record Entry(
            PricePoint point,
            long fetchedAtEpochMs,
            long expiresAtEpochMs) {

        public boolean isFresh(long nowMs) {
            return nowMs <= expiresAtEpochMs;
        }
    }

    public synchronized Optional<Entry> get(
            String fiat,
            String symbol) {

        return Optional.ofNullable(
                entries.get(key(fiat, symbol)));
    }

    public synchronized void put(
            String fiat,
            String symbol,
            PricePoint point,
            long fetchedAtEpochMs,
            long ttlMs) {

        Objects.requireNonNull(
                point,
                "Price point is required");

        Objects.requireNonNull(
                point.price,
                "Price is required");

        if (fetchedAtEpochMs < 0 || ttlMs <= 0) {

            throw new IllegalArgumentException(
                    "Invalid cache timestamps or TTL");
        }

        AssetKey key = key(fiat, symbol);

        long expiresAtEpochMs = Math.addExact(
                fetchedAtEpochMs,
                ttlMs);

        Entry current = entries.get(key);

        // Do not replace newer observations with older data.

        if (current != null
                && current.fetchedAtEpochMs() > fetchedAtEpochMs) {

            return;
        }

        entries.put(
                key,
                new Entry(
                        point,
                        fetchedAtEpochMs,
                        expiresAtEpochMs));

        // Bounded LRU eviction.

        while (entries.size() > maxEntries) {

            var iterator = entries.entrySet().iterator();

            iterator.next();
            iterator.remove();
        }
    }

    public synchronized int size() {
        return entries.size();
    }

    private static AssetKey key(
            String fiat,
            String symbol) {

        return new AssetKey(
                normalize(fiat),
                normalize(symbol));
    }

    private static String normalize(String value) {

        if (value == null || value.isBlank()) {

            throw new IllegalArgumentException(
                    "Asset key component is required");
        }

        return value.trim()
                .toUpperCase(Locale.ROOT);
    }
}