
package com.evilink.crypto_link.anomaly;

import com.evilink.crypto_link.momentum.MomentumService;
import com.evilink.crypto_link.momentum.MomentumService.MomentumRow;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AnomalyServiceTest {

    private static final String FIAT = "USD";
    private static final String VALID_SOURCE = "price-history-db";

    private MomentumService momentumService;
    private AnomalyService anomalyService;

    @BeforeEach
    void setUp() {
        momentumService = mock(MomentumService.class);
        anomalyService = new AnomalyService(momentumService);
    }

    // ---------------------------------------------------------
    // 01 - Empty momentum response
    // ---------------------------------------------------------

    @Test
    void shouldReturnEmptyWhenMomentumHasNoResults() {

        List<String> symbols = List.of("BTC", "ETH");

        when(momentumService.getMomentum(symbols, FIAT))
            .thenReturn(List.of());

        var result = anomalyService.getAnomalies(symbols, FIAT);

        assertTrue(result.anomalies().isEmpty());
        assertTrue(result.summary().contains(
            "Not enough valid recent history"
        ));

        verify(momentumService).getMomentum(symbols, FIAT);
    }

    // ---------------------------------------------------------
    // 02 - Insufficient history
    // ---------------------------------------------------------

    @Test
    void shouldExcludeInsufficientHistory() {

        var result = evaluate(List.of(
            row("BTC", "0", "0", "insufficient-history"),
            row("ETH", "0", "0", "insufficient-history")
        ));

        assertTrue(result.anomalies().isEmpty());
        assertTrue(result.summary().contains(
            "Not enough valid recent history"
        ));
    }

    // ---------------------------------------------------------
    // 03 - Invalid series
    // ---------------------------------------------------------

    @Test
    void shouldExcludeInvalidSeries() {

        var result = evaluate(List.of(
            row("BTC", "0", "0", "invalid-series"),
            row("ETH", "0", "0", "invalid-series")
        ));

        assertTrue(result.anomalies().isEmpty());
        assertTrue(result.summary().contains(
            "Not enough valid recent history"
        ));
    }

    // ---------------------------------------------------------
    // 04 - Partial coverage
    // ---------------------------------------------------------

    @Test
    void shouldExcludeInvalidRowsFromGroupAverage() {

        var result = evaluate(List.of(
            validRow("BTC", "9", "1"),
            validRow("ETH", "1", "1"),
            validRow("SOL", "1", "1"),
            row("UNKNOWN", "0", "0", "insufficient-history"),
            row("INVALID", "100", "100", "invalid-series")
        ));

        assertEquals(1, result.anomalies().size());

        var anomaly = result.anomalies().get(0);

        assertEquals("BTC", anomaly.symbol());
        assertEquals("unusual_move", anomaly.type());
        assertEquals("medium", anomaly.severity());
        assertEquals(new BigDecimal("2.45"), anomaly.score());

        assertTrue(result.summary().contains(
            "Evaluated 3 of 5 returned symbols"
        ));
    }

    // ---------------------------------------------------------
    // 05 - Single valid symbol
    // ---------------------------------------------------------

    @Test
    void shouldRequireAtLeastTwoValidSymbols() {

        var result = evaluate(List.of(
            validRow("BTC", "5", "3"),
            row("ETH", "0", "0", "insufficient-history")
        ));

        assertTrue(result.anomalies().isEmpty());

        assertTrue(result.summary().contains(
            "At least two symbols with valid history"
        ));

        assertTrue(result.summary().contains(
            "Evaluated 1 of 2 returned symbols"
        ));
    }

    // ---------------------------------------------------------
    // 06 - Flat market
    // ---------------------------------------------------------

    @Test
    void shouldHandleZeroAveragesWithoutDivisionByZero() {

        var result = evaluate(List.of(
            validRow("BTC", "0", "0"),
            validRow("ETH", "0", "0"),
            validRow("SOL", "0", "0")
        ));

        assertTrue(result.anomalies().isEmpty());

        assertTrue(result.summary().contains(
            "No significant deviations were detected"
        ));
    }

    // ---------------------------------------------------------
    // 07 - Price variation dominates
    // ---------------------------------------------------------

    @Test
    void shouldClassifyPriceVariationWhenMoveRatioDominates() {

        // Reproduces the ONE scenario studied previously.

        var result = evaluate(List.of(
            validRow("ONE", "3.43", "1.94"),
            validRow("THETA", "0.93", "0.64"),
            validRow("STABLE", "-0.52", "0.29")
        ));

        assertEquals(1, result.anomalies().size());

        var anomaly = result.anomalies().get(0);

        assertEquals("ONE", anomaly.symbol());
        assertEquals("unusual_move", anomaly.type());
        assertEquals("medium", anomaly.severity());
        assertEquals(new BigDecimal("2.11"), anomaly.score());

        assertTrue(anomaly.detail().contains(
            "absolute price variation"
        ));

        assertTrue(anomaly.detail().contains("to the upside"));
        assertTrue(anomaly.detail().contains("2.11x"));
    }

    // ---------------------------------------------------------
    // 08 - Momentum dominates
    // ---------------------------------------------------------

    @Test
    void shouldClassifyMomentumWhenMomentumRatioDominates() {

        var result = evaluate(List.of(
            validRow("RIVER", "3", "3"),
            validRow("TRUMP", "3", "0.2"),
            validRow("SOL", "3", "0.2")
        ));

        assertEquals(1, result.anomalies().size());

        var anomaly = result.anomalies().get(0);

        assertEquals("RIVER", anomaly.symbol());
        assertEquals("momentum_spike", anomaly.type());
        assertEquals("high", anomaly.severity());
        assertEquals(new BigDecimal("2.65"), anomaly.score());

        assertTrue(anomaly.detail().contains("momentum"));
        assertTrue(anomaly.detail().contains("2.65x"));

        assertFalse(anomaly.detail().contains(
            "absolute price variation"
        ));
    }

    // ---------------------------------------------------------
    // 09 - Equal ratios
    // ---------------------------------------------------------

    @Test
    void shouldPreferMomentumWhenBothRatiosAreEqual() {

        var result = evaluate(List.of(
            validRow("BTC", "5", "5"),
            validRow("ETH", "1", "1"),
            validRow("SOL", "0", "0")
        ));

        assertEquals(1, result.anomalies().size());

        var anomaly = result.anomalies().get(0);

        assertEquals("momentum_spike", anomaly.type());
        assertEquals("high", anomaly.severity());
        assertEquals(new BigDecimal("2.50"), anomaly.score());
    }

    // ---------------------------------------------------------
    // 10 - Exact detection threshold
    // ---------------------------------------------------------

    @Test
    void shouldNotDetectAnomalyAtExactlyOnePointEight() {

        // Average absolute change = 5.
        // BTC ratio = 9 / 5 = 1.8.
        // Detection requires strictly greater than 1.8.

        var result = evaluate(List.of(
            validRow("BTC", "9", "1"),
            validRow("ETH", "3", "1"),
            validRow("SOL", "3", "1")
        ));

        assertTrue(result.anomalies().isEmpty());
    }

    // ---------------------------------------------------------
    // 11 - Exact high severity threshold
    // ---------------------------------------------------------

    @Test
    void shouldClassifyExactlyTwoPointFiveAsHigh() {

        var result = evaluate(List.of(
            validRow("BTC", "5", "0"),
            validRow("ETH", "1", "0"),
            validRow("SOL", "0", "0")
        ));

        assertEquals(1, result.anomalies().size());

        var anomaly = result.anomalies().get(0);

        assertEquals("unusual_move", anomaly.type());
        assertEquals("high", anomaly.severity());
        assertEquals(new BigDecimal("2.50"), anomaly.score());
    }

    // ---------------------------------------------------------
    // 12 - Negative price variation
    // ---------------------------------------------------------

    @Test
    void shouldDescribeNegativePriceVariationCorrectly() {

        var result = evaluate(List.of(
            validRow("BTC", "-9", "1"),
            validRow("ETH", "1", "1"),
            validRow("SOL", "1", "1")
        ));

        assertEquals(1, result.anomalies().size());

        var anomaly = result.anomalies().get(0);

        assertEquals("BTC", anomaly.symbol());
        assertEquals("unusual_move", anomaly.type());
        assertEquals("medium", anomaly.severity());
        assertEquals(new BigDecimal("2.45"), anomaly.score());

        assertTrue(anomaly.detail().contains("to the downside"));
        assertFalse(anomaly.detail().contains("to the upside"));
    }

    // ---------------------------------------------------------
    // 13 - Two-symbol group
    // ---------------------------------------------------------

    @Test
    void shouldNotProduceHighSeverityWithTwoValidSymbols() {

        var result = evaluate(List.of(
            validRow("BTC", "19", "1"),
            validRow("ETH", "1", "1")
        ));

        assertEquals(1, result.anomalies().size());

        var anomaly = result.anomalies().get(0);

        assertEquals("medium", anomaly.severity());
        assertEquals(new BigDecimal("1.90"), anomaly.score());

        assertTrue(
            anomaly.score().compareTo(new BigDecimal("2.00")) <= 0
        );
    }

    // ---------------------------------------------------------
    // 14 - Balanced group
    // ---------------------------------------------------------

    @Test
    void shouldReturnNoAnomaliesForBalancedGroup() {

        var result = evaluate(List.of(
            validRow("BTC", "1.1", "0.6"),
            validRow("ETH", "1.0", "0.5"),
            validRow("SOL", "-0.9", "0.4")
        ));

        assertTrue(result.anomalies().isEmpty());

        assertTrue(result.summary().contains(
            "No significant deviations were detected"
        ));

        assertFalse(result.summary().contains("Evaluated"));
    }

    // ---------------------------------------------------------
    // 15 - Full rotate coverage (25 symbols)
    // ---------------------------------------------------------

    @Test
    void shouldEvaluateFullRotateOfTwentyFiveSymbols() {

        List<MomentumRow> rows = new ArrayList<>();

        rows.add(validRow("RIVER", "10", "1"));

        for (int i = 1; i < 25; i++) {
            rows.add(validRow("SYM" + i, "1", "1"));
        }

        var result = evaluate(rows);

        assertEquals(1, result.anomalies().size());

        var anomaly = result.anomalies().get(0);

        assertEquals("RIVER", anomaly.symbol());
        assertEquals("unusual_move", anomaly.type());
        assertEquals("high", anomaly.severity());
        assertEquals(new BigDecimal("7.35"), anomaly.score());

        assertFalse(result.summary().contains("Evaluated"));
    }

    // ---------------------------------------------------------
    // 16 - Partial rotate coverage (25 symbols)
    // ---------------------------------------------------------

    @Test
    void shouldEvaluateOnlyValidSymbolsFromPartialRotate() {

        List<MomentumRow> rows = new ArrayList<>();

        rows.add(validRow("BTC", "9", "1"));
        rows.add(validRow("ETH", "1", "1"));
        rows.add(validRow("SOL", "1", "1"));

        for (int i = 3; i < 25; i++) {

            String source = i % 2 == 0
                ? "invalid-series"
                : "insufficient-history";

            rows.add(row("SYM" + i, "0", "0", source));
        }

        var result = evaluate(rows);

        assertEquals(1, result.anomalies().size());

        var anomaly = result.anomalies().get(0);

        assertEquals("BTC", anomaly.symbol());
        assertEquals("unusual_move", anomaly.type());
        assertEquals("medium", anomaly.severity());
        assertEquals(new BigDecimal("2.45"), anomaly.score());

        assertTrue(result.summary().contains(
            "Evaluated 3 of 25 returned symbols"
        ));
    }

    // ---------------------------------------------------------
    // Test helpers
    // ---------------------------------------------------------

    private AnomalyService.AnomalyResult evaluate(
        List<MomentumRow> rows
    ) {
        List<String> symbols = rows.stream()
            .map(MomentumRow::symbol)
            .toList();

        when(momentumService.getMomentum(symbols, FIAT))
            .thenReturn(rows);

        return anomalyService.getAnomalies(symbols, FIAT);
    }

    private MomentumRow validRow(
        String symbol,
        String changePct,
        String score
    ) {
        return row(symbol, changePct, score, VALID_SOURCE);
    }

    private MomentumRow row(
        String symbol,
        String changePct,
        String score,
        String source
    ) {
        BigDecimal change = new BigDecimal(changePct);
        BigDecimal momentumScore = new BigDecimal(score);

        String direction = change.signum() > 0
            ? "up"
            : change.signum() < 0
                ? "down"
                : "flat";

        String strength =
            momentumScore.compareTo(BigDecimal.ONE) >= 0
                ? "high"
                : momentumScore.compareTo(
                    new BigDecimal("0.30")
                ) >= 0
                    ? "medium"
                    : "low";

        return new MomentumRow(
            symbol,
            direction,
            change,
            strength,
            momentumScore,
            new BigDecimal("0.000008390"),
            source
        );
    }
}
