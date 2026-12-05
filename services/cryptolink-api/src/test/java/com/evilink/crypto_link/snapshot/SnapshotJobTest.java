
package com.evilink.crypto_link.snapshot;

import com.evilink.crypto_link.breadth.BreadthService;
import com.evilink.crypto_link.breadth.BreadthService.BreadthResult;
import com.evilink.crypto_link.service.PriceService;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Constructor;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class SnapshotJobTest {

    private static final String FIAT = "USD";

    private static final String SOURCE = "price-history-db";

    private static final String TIMESTAMP =
        "2026-12-04T20:48:00-06:00";

    private static final List<String> SYMBOLS =
        List.of("BTC", "ETH");

    private SnapshotCache snapshotCache;
    private PriceService priceService;
    private BreadthService breadthService;

    private SnapshotJob snapshotJob;

    @BeforeEach
    void setUp() {

        snapshotCache = new SnapshotCache();

        priceService = mock(PriceService.class);
        breadthService = mock(BreadthService.class);

        snapshotJob = new SnapshotJob(
            snapshotCache,
            priceService,
            breadthService
        );
    }

    // ---------------------------------------------------------
    // 01 - Bullish market
    // ---------------------------------------------------------

    @Test
    void shouldDeriveBullishMoodWhenBreadthIsAboveSixty() {

        refreshWithBreadth("75", 100);

        assertEquals("bullish", currentMood());
    }

    // ---------------------------------------------------------
    // 02 - Exact bullish threshold
    // ---------------------------------------------------------

    @Test
    void shouldClassifyExactlySixtyPercentAsBullish() {

        refreshWithBreadth("60", 100);

        assertEquals("bullish", currentMood());
    }

    // ---------------------------------------------------------
    // 03 - Neutral market
    // ---------------------------------------------------------

    @Test
    void shouldDeriveNeutralMoodBetweenThresholds() {

        refreshWithBreadth("50", 100);

        assertEquals("neutral", currentMood());
    }

    // ---------------------------------------------------------
    // 04 - Exact bearish threshold
    // ---------------------------------------------------------

    @Test
    void shouldClassifyExactlyFortyPercentAsBearish() {

        refreshWithBreadth("40", 100);

        assertEquals("bearish", currentMood());
    }

    // ---------------------------------------------------------
    // 05 - Bearish market
    // ---------------------------------------------------------

    @Test
    void shouldDeriveBearishMoodWhenBreadthIsBelowForty() {

        refreshWithBreadth("25", 100);

        assertEquals("bearish", currentMood());
    }

    // ---------------------------------------------------------
    // 06 - Insufficient breadth coverage
    // ---------------------------------------------------------

    @Test
    void shouldReturnNeutralWhenBreadthCoverageIsInsufficient() {

        refreshWithBreadth("100", 4);

        assertEquals("neutral", currentMood());

        assertNotNull(snapshotCache.get());
    }

    // ---------------------------------------------------------
    // 07 - Minimum valid breadth coverage
    // ---------------------------------------------------------

    @Test
    void shouldEvaluateBreadthWithExactlyFiveAssets() {

        refreshWithBreadth("60", 5);

        assertEquals("bullish", currentMood());
    }

    // ---------------------------------------------------------
    // 08 - Breadth failure
    // ---------------------------------------------------------

    @Test
    void shouldPublishNeutralSnapshotWhenBreadthFails() {

        var prices = stubPrices();

        when(breadthService.getBreadth(FIAT))
            .thenThrow(
                new IllegalStateException(
                    "Synthetic breadth failure"
                )
            );

        assertDoesNotThrow(snapshotJob::refresh);

        var snapshot = snapshotCache.get();

        assertNotNull(snapshot);

        assertEquals(
            "neutral",
            snapshot.get("marketMood")
        );

        assertEquals(
            prices.prices,
            snapshot.get("prices")
        );

        assertEquals(
            TIMESTAMP,
            snapshot.get("asOf")
        );

        verify(priceService).getPrices(SYMBOLS, FIAT);
        verify(breadthService).getBreadth(FIAT);
    }

    // ---------------------------------------------------------
    // 09 - Snapshot publication and contract
    // ---------------------------------------------------------

    @Test
    void shouldPublishCompleteSnapshotAndPreservePrices() {

        var prices = stubPrices();

        when(breadthService.getBreadth(FIAT))
            .thenReturn(breadth("75", 100));

        snapshotJob.refresh();

        var snapshot = snapshotCache.get();

        assertNotNull(snapshot);

        assertEquals(
            Map.of(
                "asOf", TIMESTAMP,
                "provider", SOURCE,
                "fiat", FIAT,
                "source", SOURCE,
                "marketMood", "bullish",
                "prices", prices.prices
            ),
            snapshot
        );

        assertEquals(6, snapshot.size());

        assertEquals(
            new BigDecimal("50982.12345678"),
            prices.prices.get("BTC")
        );

        assertEquals(
            new BigDecimal("1734.98765432"),
            prices.prices.get("ETH")
        );

        verify(priceService).getPrices(SYMBOLS, FIAT);
        verify(breadthService).getBreadth(FIAT);
    }

    // ---------------------------------------------------------
    // 10 - Preserve last snapshot when prices fail
    // ---------------------------------------------------------

    @Test
    void shouldPreservePreviousSnapshotWhenPriceServiceFails() {

        Map<String, Object> previous = Map.of(
            "asOf", TIMESTAMP,
            "provider", SOURCE,
            "fiat", FIAT,
            "source", SOURCE,
            "marketMood", "bullish",
            "prices", Map.of(
                "BTC", new BigDecimal("50982.00"),
                "ETH", new BigDecimal("1734.00")
            )
        );

        snapshotCache.set(previous);

        when(priceService.getPrices(SYMBOLS, FIAT))
            .thenThrow(
                new IllegalStateException(
                    "Synthetic price service failure"
                )
            );

        assertThrows(
            IllegalStateException.class,
            snapshotJob::refresh
        );

        assertSame(previous, snapshotCache.get());

        assertEquals(
            "bullish",
            snapshotCache.get().get("marketMood")
        );

        verify(priceService).getPrices(SYMBOLS, FIAT);

        verifyNoInteractions(breadthService);
    }

    // ---------------------------------------------------------
    // Helpers
    // ---------------------------------------------------------

    private void refreshWithBreadth(
        String pctAbove,
        int movers
    ) {
        stubPrices();

        when(breadthService.getBreadth(FIAT))
            .thenReturn(breadth(pctAbove, movers));

        snapshotJob.refresh();

        assertNotNull(snapshotCache.get());

        verify(priceService).getPrices(SYMBOLS, FIAT);
        verify(breadthService).getBreadth(FIAT);
    }

    private String currentMood() {

        return (String) snapshotCache.get()
            .get("marketMood");
    }

    private BreadthResult breadth(
        String pctAbove,
        int movers
    ) {
        BigDecimal pct = new BigDecimal(pctAbove);

        int above = pct
            .multiply(BigDecimal.valueOf(movers))
            .divide(BigDecimal.valueOf(100))
            .intValue();

        int below = movers - above;

        return new BreadthResult(
            pct,
            above,
            below,
            0,          // neutral
            0,          // excluded
            movers,
            48,         // MA window points
            "Synthetic breadth reading."
        );
    }

    private PriceService.Result stubPrices() {

        PriceService.Result result = priceResult();

        when(priceService.getPrices(SYMBOLS, FIAT))
            .thenReturn(result);

        return result;
    }

    private PriceService.Result priceResult() {

        Map<String, BigDecimal> prices = Map.of(
            "BTC", new BigDecimal("50982.12345678"),
            "ETH", new BigDecimal("1734.98765432")
        );

        Map<String, BigDecimal> change24h = Map.of(
            "BTC", new BigDecimal("-0.69"),
            "ETH", new BigDecimal("0.25")
        );

        Map<String, BigDecimal> marketCap = Map.of(
            "BTC", new BigDecimal("1000000000000"),
            "ETH", new BigDecimal("200000000000")
        );

        try {

            Constructor<PriceService.Result> constructor =
                PriceService.Result.class.getDeclaredConstructor(
                    Map.class,
                    Map.class,
                    Map.class,
                    String.class,
                    String.class,
                    String.class
                );

            constructor.setAccessible(true);

            return constructor.newInstance(
                prices,
                change24h,
                marketCap,
                FIAT,
                SOURCE,
                TIMESTAMP
            );

        } catch (ReflectiveOperationException e) {

            throw new AssertionError(
                "Unable to construct PriceService.Result "
                    + "for unit testing",
                e
            );
        }
    }
}
