
package com.evilink.crypto_link.movers;

import com.evilink.crypto_link.history.HistoricalPricesRepository;
import com.evilink.crypto_link.trends.TrendService;
import com.evilink.crypto_link.trends.TrendService.TrendRow;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class MoverServiceTest {

    private static final String FIAT = "USD";
    private static final String VALID_SOURCE = "price-history-db";

    private TrendService trendService;
    private HistoricalPricesRepository historyRepo;
    private MoverService moverService;

    @BeforeEach
    void setUp() {
        trendService = mock(TrendService.class);
        historyRepo = mock(HistoricalPricesRepository.class);

        moverService = new MoverService(
            trendService,
            historyRepo
        );
    }

    @AfterEach
    void verifyRepositoryIsolation() {

        // Movers V1 must not access historical_prices.
        verifyNoInteractions(historyRepo);
    }

    // ---------------------------------------------------------
    // 01 - Empty response
    // ---------------------------------------------------------

    @Test
    void shouldReturnEmptyListsWhenTrendsAreEmpty() {

        var result = evaluate(List.of(), 10);

        assertTrue(result.gainers().isEmpty());
        assertTrue(result.losers().isEmpty());
    }

    // ---------------------------------------------------------
    // 02 - Insufficient history
    // ---------------------------------------------------------

    @Test
    void shouldExcludeInsufficientHistory() {

        var result = evaluate(List.of(
            row("BTC", "10", "insufficient-history"),
            row("ETH", "-10", "insufficient-history")
        ), 10);

        assertTrue(result.gainers().isEmpty());
        assertTrue(result.losers().isEmpty());
    }

    // ---------------------------------------------------------
    // 03 - Invalid series
    // ---------------------------------------------------------

    @Test
    void shouldExcludeInvalidSeries() {

        var result = evaluate(List.of(
            row("BTC", "20", "invalid-series"),
            row("ETH", "-20", "invalid-series")
        ), 10);

        assertTrue(result.gainers().isEmpty());
        assertTrue(result.losers().isEmpty());
    }

    // ---------------------------------------------------------
    // 04 - Null changePct
    // ---------------------------------------------------------

    @Test
    void shouldExcludeNullChangePercentage() {

        var result = evaluate(List.of(
            row("BTC", null, VALID_SOURCE),
            validRow("ETH", "2.50"),
            validRow("SOL", "-1.50")
        ), 10);

        assertEquals(
            List.of("ETH"),
            symbolsOf(result.gainers())
        );

        assertEquals(
            List.of("SOL"),
            symbolsOf(result.losers())
        );
    }

    // ---------------------------------------------------------
    // 05 - Gainers ordering
    // ---------------------------------------------------------

    @Test
    void shouldSortGainersByDescendingChangePercentage() {

        var result = evaluate(List.of(
            validRow("BTC", "1.50"),
            validRow("ETH", "5.20"),
            validRow("SOL", "3.10"),
            validRow("BNB", "-2.00")
        ), 10);

        assertEquals(
            List.of("ETH", "SOL", "BTC"),
            symbolsOf(result.gainers())
        );

        assertEquals(
            List.of("BNB"),
            symbolsOf(result.losers())
        );
    }

    // ---------------------------------------------------------
    // 06 - Losers ordering
    // ---------------------------------------------------------

    @Test
    void shouldSortLosersByAscendingChangePercentage() {

        var result = evaluate(List.of(
            validRow("BTC", "-1.50"),
            validRow("ETH", "-5.20"),
            validRow("SOL", "-3.10"),
            validRow("BNB", "2.00")
        ), 10);

        assertEquals(
            List.of("ETH", "SOL", "BTC"),
            symbolsOf(result.losers())
        );

        assertEquals(
            List.of("BNB"),
            symbolsOf(result.gainers())
        );
    }

    // ---------------------------------------------------------
    // 07 - Zero change
    // ---------------------------------------------------------

    @Test
    void shouldExcludeZeroButIncludeNonZeroFlatTrends() {

        var result = evaluate(List.of(
            validRow("BTC", "0"),
            validRow("ETH", "0.00"),
            validRow("SOL", "0.10"),
            validRow("BNB", "-0.10")
        ), 10);

        assertEquals(
            List.of("SOL"),
            symbolsOf(result.gainers())
        );

        assertEquals(
            List.of("BNB"),
            symbolsOf(result.losers())
        );

        assertEquals(
            "flat",
            result.gainers().get(0).direction()
        );

        assertEquals(
            "flat",
            result.losers().get(0).direction()
        );
    }

    // ---------------------------------------------------------
    // 08 - Independent limit
    // ---------------------------------------------------------

    @Test
    void shouldApplyLimitIndependentlyToGainersAndLosers() {

        var result = evaluate(List.of(
            validRow("BTC", "1"),
            validRow("ETH", "5"),
            validRow("SOL", "3"),
            validRow("BNB", "-1"),
            validRow("XRP", "-5"),
            validRow("ADA", "-3")
        ), 2);

        assertEquals(2, result.gainers().size());
        assertEquals(2, result.losers().size());

        assertEquals(
            List.of("ETH", "SOL"),
            symbolsOf(result.gainers())
        );

        assertEquals(
            List.of("XRP", "ADA"),
            symbolsOf(result.losers())
        );
    }

    // ---------------------------------------------------------
    // 09 - Zero limit
    // ---------------------------------------------------------

    @Test
    void shouldReturnEmptyListsWhenServiceLimitIsZero() {

        var result = evaluate(List.of(
            validRow("BTC", "5"),
            validRow("ETH", "-5")
        ), 0);

        assertTrue(result.gainers().isEmpty());
        assertTrue(result.losers().isEmpty());
    }

    // ---------------------------------------------------------
    // 10 - Partial coverage
    // ---------------------------------------------------------

    @Test
    void shouldRankOnlyValidTrendsFromMixedSources() {

        var result = evaluate(List.of(
            validRow("BTC", "2.50"),
            validRow("ETH", "-1.75"),

            row("INVALID", "100", "invalid-series"),
            row("UNKNOWN", "-100", "insufficient-history"),
            row("EXTERNAL", "200", "external-provider"),
            row("NULLSOURCE", "-200", null),

            row("SOL", "4.25", "PRICE-HISTORY-DB")
        ), 10);

        assertEquals(
            List.of("SOL", "BTC"),
            symbolsOf(result.gainers())
        );

        assertEquals(
            List.of("ETH"),
            symbolsOf(result.losers())
        );
    }

    // ---------------------------------------------------------
    // 11 - Decimal precision
    // ---------------------------------------------------------

    @Test
    void shouldPreserveMicropricesAndDecimalPrecision() {

        var first = new TrendRow(
            "ASTRO",
            "flat",
            new BigDecimal("0.00000002"),
            new BigDecimal("0.00000002"),
            new BigDecimal("0.000008390"),
            VALID_SOURCE
        );

        var second = new TrendRow(
            "HI",
            "flat",
            new BigDecimal("0.00000001"),
            new BigDecimal("0.00000001"),
            new BigDecimal("0.000000125"),
            VALID_SOURCE
        );

        var result = evaluate(
            List.of(second, first),
            10
        );

        assertEquals(
            List.of("ASTRO", "HI"),
            symbolsOf(result.gainers())
        );

        assertEquals(
            new BigDecimal("0.000008390"),
            result.gainers().get(0).last()
        );

        assertEquals(
            new BigDecimal("0.00000002"),
            result.gainers().get(0).changePct()
        );

        assertEquals(
            new BigDecimal("0.000000125"),
            result.gainers().get(1).last()
        );

        assertSame(first, result.gainers().get(0));
        assertSame(second, result.gainers().get(1));
    }

    // ---------------------------------------------------------
    // 12 - Full rotate coverage (25 symbols)
    // ---------------------------------------------------------

    @Test
    void shouldRankFullRotateOfTwentyFiveSymbols() {

        List<TrendRow> rows = new ArrayList<>();

        // 12 positive trends.
        for (int i = 1; i <= 12; i++) {
            rows.add(validRow(
                "GAINER" + i,
                String.valueOf(i)
            ));
        }

        // 12 negative trends.
        for (int i = 1; i <= 12; i++) {
            rows.add(validRow(
                "LOSER" + i,
                String.valueOf(-i)
            ));
        }

        // One neutral trend.
        rows.add(validRow("FLAT", "0"));

        assertEquals(25, rows.size());

        var result = evaluate(rows, 10);

        assertEquals(10, result.gainers().size());
        assertEquals(10, result.losers().size());

        assertEquals(
            List.of(
                "GAINER12", "GAINER11", "GAINER10",
                "GAINER9", "GAINER8", "GAINER7",
                "GAINER6", "GAINER5", "GAINER4",
                "GAINER3"
            ),
            symbolsOf(result.gainers())
        );

        assertEquals(
            List.of(
                "LOSER12", "LOSER11", "LOSER10",
                "LOSER9", "LOSER8", "LOSER7",
                "LOSER6", "LOSER5", "LOSER4",
                "LOSER3"
            ),
            symbolsOf(result.losers())
        );
    }

    // ---------------------------------------------------------
    // 13 - Negative service limit
    // ---------------------------------------------------------

    @Test
    void shouldRejectNegativeServiceLimit() {

        List<String> symbols = List.of("BTC", "ETH");

        when(trendService.getTrends(symbols, FIAT))
            .thenReturn(List.of(
                validRow("BTC", "5"),
                validRow("ETH", "-5")
            ));

        assertThrows(
            IllegalArgumentException.class,
            () -> moverService.getMovers(
                symbols,
                FIAT,
                -1
            )
        );
    }

    // ---------------------------------------------------------
    // Test helpers
    // ---------------------------------------------------------

    private MoverService.MoversResult evaluate(
        List<TrendRow> rows,
        int limit
    ) {
        List<String> symbols = symbolsOf(rows);

        when(trendService.getTrends(symbols, FIAT))
            .thenReturn(rows);

        var result = moverService.getMovers(
            symbols,
            FIAT,
            limit
        );

        verify(trendService).getTrends(symbols, FIAT);

        return result;
    }

    private List<String> symbolsOf(List<TrendRow> rows) {
        return rows.stream()
            .map(TrendRow::symbol)
            .toList();
    }

    private TrendRow validRow(
        String symbol,
        String changePct
    ) {
        return row(symbol, changePct, VALID_SOURCE);
    }

    private TrendRow row(
        String symbol,
        String changePct,
        String source
    ) {
        BigDecimal change = changePct == null
            ? null
            : new BigDecimal(changePct);

        String direction = "flat";

        if (change != null) {
            if (change.compareTo(
                new BigDecimal("0.20")) > 0) {

                direction = "up";

            } else if (change.compareTo(
                new BigDecimal("-0.20")) < 0) {

                direction = "down";
            }
        }

        return new TrendRow(
            symbol,
            direction,
            change,
            change == null
                ? BigDecimal.ZERO
                : change.abs(),
            new BigDecimal("0.000008390"),
            source
        );
    }
}
