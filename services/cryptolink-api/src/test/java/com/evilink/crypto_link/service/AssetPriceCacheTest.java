package com.evilink.crypto_link.service;

import com.evilink.crypto_link.service.CoinGeckoPriceProvider.PricePoint;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.*;

class AssetPriceCacheTest {

    private static final long FETCHED_AT = 1_000_000L;

    private static final long TTL = 50_000L;

    private PricePoint point(String price) {

        return new PricePoint(
                new BigDecimal(price),
                new BigDecimal("1.25"),
                new BigDecimal("123456.78"));
    }

    @Test
    void shouldNormalizeAssetKeys() {

        var cache = new AssetPriceCache();

        cache.put(
                " usd ",
                " btc ",
                point("48000.25"),
                FETCHED_AT,
                TTL);

        assertTrue(
                cache.get("USD", "BTC").isPresent());

        assertEquals(1, cache.size());
    }

    @Test
    void shouldIsolatePricesByFiat() {

        var cache = new AssetPriceCache();

        cache.put(
                "USD", "BTC",
                point("48000"),
                FETCHED_AT, TTL);

        cache.put(
                "MXN", "BTC",
                point("864000"),
                FETCHED_AT, TTL);

        assertEquals(
                new BigDecimal("48000"),
                cache.get("USD", "BTC")
                        .orElseThrow()
                        .point().price);

        assertEquals(
                new BigDecimal("864000"),
                cache.get("MXN", "BTC")
                        .orElseThrow()
                        .point().price);

        assertEquals(2, cache.size());
    }

    @Test
    void shouldPreserveMicroPriceAndRichFields() {

        var cache = new AssetPriceCache();

        PricePoint original = point("0.000008390");

        cache.put(
                "USD", "TEST",
                original,
                FETCHED_AT, TTL);

        var entry = cache.get("USD", "TEST")
                .orElseThrow();

        assertEquals(
                new BigDecimal("0.000008390"),
                entry.point().price);

        assertEquals(
                original.change24h,
                entry.point().change24h);

        assertEquals(
                original.marketCap,
                entry.point().marketCap);
    }

    @Test
    void shouldEvaluateFreshnessAndRetainStaleEntry() {

        var cache = new AssetPriceCache();

        cache.put(
                "USD", "BTC",
                point("48000"),
                FETCHED_AT, TTL);

        var entry = cache.get("USD", "BTC")
                .orElseThrow();

        assertTrue(
                entry.isFresh(FETCHED_AT));

        assertTrue(
                entry.isFresh(FETCHED_AT + TTL));

        assertFalse(
                entry.isFresh(FETCHED_AT + TTL + 1));

        // Expired entries remain available for fallback.
        assertTrue(
                cache.get("USD", "BTC").isPresent());
    }

    @Test
    void shouldEvictLeastRecentlyUsedEntry() {

        var cache = new AssetPriceCache(2);

        cache.put(
                "USD", "BTC",
                point("48000"),
                FETCHED_AT, TTL);

        cache.put(
                "USD", "ETH",
                point("1400"),
                FETCHED_AT, TTL);

        // BTC becomes most recently used.
        cache.get("USD", "BTC");

        cache.put(
                "USD", "SOL",
                point("60"),
                FETCHED_AT, TTL);

        assertEquals(2, cache.size());

        assertTrue(
                cache.get("USD", "BTC").isPresent());

        assertTrue(
                cache.get("USD", "ETH").isEmpty());

        assertTrue(
                cache.get("USD", "SOL").isPresent());
    }

    @Test
    void shouldNotOverwriteNewerObservation() {

        var cache = new AssetPriceCache();

        cache.put(
                "USD", "BTC",
                point("48000"),
                FETCHED_AT + 1000,
                TTL);

        cache.put(
                "USD", "BTC",
                point("47000"),
                FETCHED_AT,
                TTL);

        var entry = cache.get("USD", "BTC")
                .orElseThrow();

        assertEquals(
                new BigDecimal("48000"),
                entry.point().price);

        assertEquals(
                FETCHED_AT + 1000,
                entry.fetchedAtEpochMs());
    }

    @Test
    void shouldRejectInvalidTtl() {

        var cache = new AssetPriceCache();

        assertThrows(
                IllegalArgumentException.class,
                () -> cache.put(
                        "USD", "BTC",
                        point("48000"),
                        FETCHED_AT,
                        0));

        assertEquals(0, cache.size());
    }
}