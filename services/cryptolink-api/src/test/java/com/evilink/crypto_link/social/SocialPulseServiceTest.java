
package com.evilink.crypto_link.social;

import com.evilink.crypto_link.trends.TrendService;
import com.evilink.crypto_link.trends.TrendService.TrendRow;

import com.evilink.crypto_link.momentum.MomentumService;
import com.evilink.crypto_link.momentum.MomentumService.MomentumRow;

import com.evilink.crypto_link.movers.MoverService;
import com.evilink.crypto_link.movers.MoverService.MoversResult;

import com.evilink.crypto_link.regime.RegimeService;
import com.evilink.crypto_link.regime.RegimeService.RegimeResult;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class SocialPulseServiceTest {

    private static final String FIAT = "USD";
    private static final String VALID_SOURCE = "price-history-db";

    private static final List<String> SYMBOLS =
        List.of("BTC", "ETH", "SOL", "BNB", "XRP");

    private TrendService trendService;
    private MomentumService momentumService;
    private MoverService moverService;
    private RegimeService regimeService;

    private SocialPulseService socialPulseService;

    @BeforeEach
    void setUp() {

        trendService = mock(TrendService.class);
        momentumService = mock(MomentumService.class);
        moverService = mock(MoverService.class);
        regimeService = mock(RegimeService.class);

        socialPulseService = new SocialPulseService(
            trendService,
            momentumService,
            moverService,
            regimeService
        );
    }

    // ---------------------------------------------------------
    // 01 - Empty response
    // ---------------------------------------------------------

    @Test
    void shouldReturnInsufficientHistoryWhenBothServicesAreEmpty() {

        stubBase(SYMBOLS, List.of(), List.of());

        var result = socialPulseService.getSocialPulse(
            SYMBOLS, FIAT
        );

        assertInsufficientHistory(result);

        verifyNoInteractions(moverService, regimeService);
    }

    // ---------------------------------------------------------
    // 02 - Insufficient history
    // ---------------------------------------------------------

    @Test
    void shouldExcludeInsufficientHistory() {

        stubBase(
            SYMBOLS,
            List.of(
                trendRow("BTC", "0", "insufficient-history")
            ),
            List.of(
                momentumRow("BTC", "0", "0",
                    "insufficient-history")
            )
        );

        var result = socialPulseService.getSocialPulse(
            SYMBOLS, FIAT
        );

        assertInsufficientHistory(result);

        verifyNoInteractions(moverService, regimeService);
    }

    // ---------------------------------------------------------
    // 03 - Invalid series
    // ---------------------------------------------------------

    @Test
    void shouldExcludeInvalidSeriesEvenWithNonZeroScores() {

        stubBase(
            SYMBOLS,
            List.of(
                trendRow("BTC", "100", "invalid-series")
            ),
            List.of(
                momentumRow("BTC", "100", "100",
                    "invalid-series")
            )
        );

        var result = socialPulseService.getSocialPulse(
            SYMBOLS, FIAT
        );

        assertInsufficientHistory(result);

        verifyNoInteractions(moverService, regimeService);
    }

    // ---------------------------------------------------------
    // 04 - Null scores
    // ---------------------------------------------------------

    @Test
    void shouldExcludeRowsWithNullScores() {

        var trend = new TrendRow(
            "BTC",
            "up",
            bd("1"),
            null,
            bd("50000"),
            VALID_SOURCE
        );

        var momentum = new MomentumRow(
            "BTC",
            "up",
            bd("1"),
            "medium",
            null,
            bd("50000"),
            VALID_SOURCE
        );

        stubBase(
            SYMBOLS,
            List.of(trend),
            List.of(momentum)
        );

        var result = socialPulseService.getSocialPulse(
            SYMBOLS, FIAT
        );

        assertInsufficientHistory(result);

        verifyNoInteractions(moverService, regimeService);
    }

    // ---------------------------------------------------------
    // 05 - Partial coverage
    // ---------------------------------------------------------

    @Test
    void shouldCalculateScoreUsingOnlyValidRows() {

        var result = evaluate(
            List.of(
                trend("BTC", "1"),
                trendRow("ETH", "100", "invalid-series"),
                trendRow("SOL", "0", "insufficient-history")
            ),
            List.of(
                momentum("BTC", "1", "0.5"),
                momentumRow("ETH", "100", "100",
                    "invalid-series"),
                momentumRow("SOL", "0", "0",
                    "insufficient-history")
            ),
            emptyMovers(),
            regime("neutral", "0")
        );

        // Trends: 1 * 20 = 20
        // Momentum: 0.5 * 30 = 15
        // Movers: 0
        // Regime: 0
        // Total: 35

        assertEquals(35, result.score());

        assertEquals(
            List.of("BTC"),
            result.topAssets()
        );

        assertTrue(result.summary().contains(
            "Valid history coverage: trends 1/3, momentum 1/3."
        ));
    }

    // ---------------------------------------------------------
    // 06 - Valid flat market
    // ---------------------------------------------------------

    @Test
    void shouldReturnZeroForValidFlatMarket() {

        var result = evaluate(
            List.of(
                trend("BTC", "0"),
                trend("ETH", "0")
            ),
            List.of(
                momentum("BTC", "0", "0"),
                momentum("ETH", "0", "0")
            ),
            emptyMovers(),
            regime("neutral", "0")
        );

        assertEquals("neutral", result.state());
        assertEquals(0, result.score());
        assertEquals("low", result.breadth());
        assertEquals("low", result.conviction());

        assertTrue(result.topAssets().isEmpty());

        assertTrue(result.summary().contains(
            "No measurable market pulse was detected"
        ));

        assertFalse(result.tags().contains(
            "insufficient history"
        ));
    }

    // ---------------------------------------------------------
    // 07 - Bullish state
    // ---------------------------------------------------------

    @Test
    void shouldClassifyBullishMarket() {

        var result = evaluate(
            List.of(
                trend("BTC", "1.2"),
                trend("ETH", "0.8")
            ),
            List.of(
                momentum("BTC", "1.2", "0.6"),
                momentum("ETH", "0.8", "0.4")
            ),
            emptyMovers(),
            regime("bullish", "0.7")
        );

        assertEquals("bullish", result.state());

        // 20 + 15 + 0 + 14 = 49
        assertEquals(49, result.score());

        assertTrue(result.summary().contains(
            "Market activity shows a bullish bias"
        ));

        assertTrue(result.tags().contains(
            "bullish narrative"
        ));
    }

    // ---------------------------------------------------------
    // 08 - Bearish state
    // ---------------------------------------------------------

    @Test
    void shouldClassifyBearishMarket() {

        var result = evaluate(
            List.of(
                trend("BTC", "-1.2"),
                trend("ETH", "-0.8")
            ),
            List.of(
                momentum("BTC", "-1.2", "0.6"),
                momentum("ETH", "-0.8", "0.4")
            ),
            emptyMovers(),
            regime("bearish", "0.7")
        );

        assertEquals("bearish", result.state());
        assertEquals(49, result.score());

        assertTrue(result.summary().contains(
            "Market activity shows a bearish bias"
        ));

        assertTrue(result.tags().contains(
            "risk-off tone"
        ));
    }

    // ---------------------------------------------------------
    // 09 - Mixed state
    // ---------------------------------------------------------

    @Test
    void shouldClassifyMixedMarket() {

        var result = evaluate(
            List.of(
                trend("BTC", "1"),
                trend("ETH", "-1")
            ),
            List.of(
                momentum("BTC", "1", "0.5"),
                momentum("ETH", "-1", "0.5")
            ),
            emptyMovers(),
            regime("mixed", "0.2")
        );

        assertEquals("mixed", result.state());

        assertTrue(result.summary().contains(
            "Market activity is mixed across"
        ));

        assertTrue(result.tags().contains(
            "mixed sentiment"
        ));
    }

    // ---------------------------------------------------------
    // 10 - Neutral state
    // ---------------------------------------------------------

    @Test
    void shouldRemainNeutralWhenDirectionalStrengthIsWeak() {

        var result = evaluate(
            List.of(
                trend("BTC", "0.10"),
                trend("ETH", "0.10")
            ),
            List.of(
                momentum("BTC", "0.10", "0.05"),
                momentum("ETH", "0.10", "0.05")
            ),
            emptyMovers(),
            regime("bullish", "0.10")
        );

        assertEquals("neutral", result.state());
        assertEquals(12, result.score());

        assertTrue(result.summary().contains(
            "Market activity remains neutral"
        ));
    }

    // ---------------------------------------------------------
    // 11 - Breadth classification
    // ---------------------------------------------------------

    @Test
    void shouldClassifyBroadSelectiveAndLowBreadth() {

        var trends = List.of(
            trend("BTC", "1"),
            trend("ETH", "1"),
            trend("SOL", "-1"),
            trend("BNB", "-1")
        );

        var momentum = List.of(
            momentum("BTC", "1", "0.5")
        );

        var broad = evaluate(
            trends,
            momentum,
            new MoversResult(
                List.of(trends.get(0), trends.get(1)),
                List.of(trends.get(2), trends.get(3))
            ),
            regime("mixed", "0.2")
        );

        assertEquals("broad", broad.breadth());

        var selective = evaluate(
            trends,
            momentum,
            new MoversResult(
                List.of(trends.get(0)),
                List.of(trends.get(2))
            ),
            regime("mixed", "0.2")
        );

        assertEquals("selective", selective.breadth());

        var low = evaluate(
            trends,
            momentum,
            new MoversResult(
                List.of(trends.get(0)),
                List.of()
            ),
            regime("neutral", "0.2")
        );

        assertEquals("low", low.breadth());
    }

    // ---------------------------------------------------------
    // 12 - Conviction classification
    // ---------------------------------------------------------

    @Test
    void shouldClassifyStrongModerateAndLowConviction() {

        var strong = evaluate(
            List.of(trend("BTC", "1")),
            List.of(momentum("BTC", "1", "0.6")),
            emptyMovers(),
            regime("bullish", "0.5")
        );

        // (1 + 0.6 + 0.5) / 3 = 0.70
        assertEquals("strong", strong.conviction());

        var moderate = evaluate(
            List.of(trend("BTC", "0.4")),
            List.of(momentum("BTC", "0.4", "0.3")),
            emptyMovers(),
            regime("neutral", "0.2")
        );

        // (0.4 + 0.3 + 0.2) / 3 = 0.30
        assertEquals("moderate", moderate.conviction());

        var low = evaluate(
            List.of(trend("BTC", "0.1")),
            List.of(momentum("BTC", "0.1", "0.05")),
            emptyMovers(),
            regime("neutral", "0.1")
        );

        assertEquals("low", low.conviction());
    }

    // ---------------------------------------------------------
    // 13 - Concentrated leadership
    // ---------------------------------------------------------

    @Test
    void shouldDetectConcentratedLeadership() {

        var result = evaluate(
            List.of(
                trend("BTC", "3"),
                trend("ETH", "1"),
                trend("SOL", "0.5")
            ),
            List.of(
                momentum("BTC", "3", "1.5"),
                momentum("ETH", "1", "0.5")
            ),
            emptyMovers(),
            regime("bullish", "0.6")
        );

        assertEquals(
            "concentrated",
            result.leadership()
        );

        assertTrue(result.tags().contains(
            "concentrated leadership"
        ));
    }

    // ---------------------------------------------------------
    // 14 - Distributed leadership
    // ---------------------------------------------------------

    @Test
    void shouldDetectDistributedLeadership() {

        var result = evaluate(
            List.of(
                trend("BTC", "1.2"),
                trend("ETH", "1.1"),
                trend("SOL", "1.0")
            ),
            List.of(
                momentum("BTC", "1.2", "0.6"),
                momentum("ETH", "1.1", "0.5")
            ),
            emptyMovers(),
            regime("bullish", "0.6")
        );

        assertEquals(
            "distributed",
            result.leadership()
        );

        assertTrue(result.tags().contains(
            "distributed leadership"
        ));
    }

    // ---------------------------------------------------------
    // 15 - Minimum score with real activity
    // ---------------------------------------------------------

    @Test
    void shouldApplyMinimumScoreOnlyWhenActivityExists() {

        var result = evaluate(
            List.of(
                trend("BTC", "0.01")
            ),
            List.of(
                momentum("BTC", "0.01", "0.01")
            ),
            emptyMovers(),
            regime("neutral", "0")
        );

        // Raw contributions round to zero.
        // Real non-zero activity activates the minimum.

        assertEquals(12, result.score());

        assertEquals(
            List.of("BTC"),
            result.topAssets()
        );
    }

    // ---------------------------------------------------------
    // 16 - Maximum score
    // ---------------------------------------------------------

    @Test
    void shouldCapScoreAtOneHundred() {

        var trends = List.of(
            trend("BTC", "10"),
            trend("ETH", "9"),
            trend("SOL", "-8"),
            trend("BNB", "-7")
        );

        var result = evaluate(
            trends,
            List.of(
                momentum("BTC", "10", "5"),
                momentum("ETH", "9", "4")
            ),
            new MoversResult(
                List.of(trends.get(0), trends.get(1)),
                List.of(trends.get(2), trends.get(3))
            ),
            regime("bullish", "1")
        );

        // 35 + 25 + 20 + 20 = 100

        assertEquals(100, result.score());
        assertEquals("bullish", result.state());
    }

    // ---------------------------------------------------------
    // 17 - Deduplicated top assets
    // ---------------------------------------------------------

    @Test
    void shouldDeduplicateTopAssetsAcrossAllDerivatives() {

        var btc = trend("BTC", "3");
        var eth = trend("ETH", "1");

        var result = evaluate(
            List.of(btc, eth),
            List.of(
                momentum("BTC", "3", "2"),
                momentum("ETH", "1", "0.5")
            ),
            new MoversResult(
                List.of(btc, eth),
                List.of()
            ),
            regime("bullish", "0.5")
        );

        assertEquals(
            List.of("BTC", "ETH"),
            result.topAssets()
        );

        assertEquals(
            result.topAssets().size(),
            new HashSet<>(result.topAssets()).size()
        );
    }

    // ---------------------------------------------------------
    // 18 - Exclusion of zero scores
    // ---------------------------------------------------------

    @Test
    void shouldNotIncludeInactiveSymbolsAsTopAssets() {

        var result = evaluate(
            List.of(
                trend("BTC", "1"),
                trend("ETH", "0"),
                trend("SOL", "0")
            ),
            List.of(
                momentum("BTC", "1", "0.5"),
                momentum("ETH", "0", "0"),
                momentum("SOL", "0", "0")
            ),
            emptyMovers(),
            regime("neutral", "0")
        );

        assertEquals(
            List.of("BTC"),
            result.topAssets()
        );

        assertFalse(result.topAssets().contains("ETH"));
        assertFalse(result.topAssets().contains("SOL"));
    }

    // ---------------------------------------------------------
    // 19 - Result size limits
    // ---------------------------------------------------------

    @Test
    void shouldLimitTopAssetsAndTagsToFiveElements() {

        var result = evaluate(
            List.of(
                trend("BTC", "3"),
                trend("ETH", "2")
            ),
            List.of(
                momentum("SOL", "2", "1.5"),
                momentum("BNB", "1", "0.5")
            ),
            new MoversResult(
                List.of(
                    trend("XRP", "2"),
                    trend("ADA", "1")
                ),
                List.of()
            ),
            regime("bullish", "0.8")
        );

        assertEquals(5, result.topAssets().size());

        assertEquals(
            List.of("BTC", "ETH", "SOL", "BNB", "XRP"),
            result.topAssets()
        );

        assertTrue(result.tags().size() <= 5);

        assertEquals(
            result.tags().size(),
            new HashSet<>(result.tags()).size()
        );
    }

    // ---------------------------------------------------------
    // 20 - Partial rotate coverage (25 symbols)
    // ---------------------------------------------------------

    @Test
    void shouldEvaluatePartialRotateOfTwentyFiveSymbols() {

        List<String> symbols = new ArrayList<>();
        List<TrendRow> trends = new ArrayList<>();
        List<MomentumRow> momentum = new ArrayList<>();

        for (int i = 0; i < 25; i++) {

            String symbol = "SYM" + i;
            symbols.add(symbol);

            if (i < 5) {

                trends.add(trend(symbol, "1"));

                momentum.add(
                    momentum(symbol, "1", "0.5")
                );

            } else {

                String source = i % 2 == 0
                    ? "invalid-series"
                    : "insufficient-history";

                trends.add(
                    trendRow(symbol, "0", source)
                );

                momentum.add(
                    momentumRow(symbol, "0", "0", source)
                );
            }
        }

        stubBase(symbols, trends, momentum);

        stubDerived(
            symbols,
            new MoversResult(
                List.of(
                    trends.get(0),
                    trends.get(1),
                    trends.get(2)
                ),
                List.of()
            ),
            regime("bullish", "0.5")
        );

        var result = socialPulseService.getSocialPulse(
            symbols, FIAT
        );

        // Trends: 20
        // Momentum: 15
        // Movers: 15
        // Regime: 10
        // Total: 60

        assertEquals(60, result.score());

        assertEquals("bullish", result.state());
        assertEquals("selective", result.breadth());
        assertEquals("strong", result.conviction());

        assertTrue(result.summary().contains(
            "Valid history coverage: trends 5/25, momentum 5/25."
        ));

        assertTrue(
            result.topAssets().stream()
                .allMatch(s -> symbols.subList(0, 5).contains(s))
        );

        verify(trendService).getTrends(symbols, FIAT);
        verify(momentumService).getMomentum(symbols, FIAT);
        verify(moverService).getMovers(symbols, FIAT, 3);
        verify(regimeService).getRegime(symbols, FIAT);
    }

    // ---------------------------------------------------------
    // Helpers
    // ---------------------------------------------------------

    private void assertInsufficientHistory(
        SocialPulseService.SocialPulseResult result
    ) {
        assertEquals("neutral", result.state());
        assertEquals(0, result.score());
        assertEquals("low", result.breadth());
        assertEquals("low", result.conviction());
        assertEquals("mixed", result.leadership());

        assertTrue(result.topAssets().isEmpty());

        assertEquals(
            List.of("insufficient history"),
            result.tags()
        );

        assertTrue(result.summary().contains(
            "Not enough valid recent history"
        ));
    }

    private SocialPulseService.SocialPulseResult evaluate(
        List<TrendRow> trends,
        List<MomentumRow> momentum,
        MoversResult movers,
        RegimeResult regime
    ) {
        stubBase(SYMBOLS, trends, momentum);
        stubDerived(SYMBOLS, movers, regime);

        return socialPulseService.getSocialPulse(
            SYMBOLS, FIAT
        );
    }

    private void stubBase(
        List<String> symbols,
        List<TrendRow> trends,
        List<MomentumRow> momentum
    ) {
        when(trendService.getTrends(symbols, FIAT))
            .thenReturn(trends);

        when(momentumService.getMomentum(symbols, FIAT))
            .thenReturn(momentum);
    }

    private void stubDerived(
        List<String> symbols,
        MoversResult movers,
        RegimeResult regime
    ) {
        when(moverService.getMovers(symbols, FIAT, 3))
            .thenReturn(movers);

        when(regimeService.getRegime(symbols, FIAT))
            .thenReturn(regime);
    }

    private TrendRow trend(
        String symbol,
        String changePct
    ) {
        return trendRow(symbol, changePct, VALID_SOURCE);
    }

    private TrendRow trendRow(
        String symbol,
        String changePct,
        String source
    ) {
        BigDecimal change = bd(changePct);

        String direction =
            change.compareTo(bd("0.20")) > 0
                ? "up"
                : change.compareTo(bd("-0.20")) < 0
                    ? "down"
                    : "flat";

        return new TrendRow(
            symbol,
            direction,
            change,
            change.abs(),
            bd("0.000008390"),
            source
        );
    }

    private MomentumRow momentum(
        String symbol,
        String changePct,
        String score
    ) {
        return momentumRow(
            symbol, changePct, score, VALID_SOURCE
        );
    }

    private MomentumRow momentumRow(
        String symbol,
        String changePct,
        String score,
        String source
    ) {
        BigDecimal change = bd(changePct);
        BigDecimal momentumScore = bd(score);

        String direction = change.signum() > 0
            ? "up"
            : change.signum() < 0
                ? "down"
                : "flat";

        String strength =
            momentumScore.compareTo(BigDecimal.ONE) >= 0
                ? "high"
                : momentumScore.compareTo(bd("0.30")) >= 0
                    ? "medium"
                    : "low";

        return new MomentumRow(
            symbol,
            direction,
            change,
            strength,
            momentumScore,
            bd("0.000008390"),
            source
        );
    }

    private RegimeResult regime(
        String state,
        String confidence
    ) {
        BigDecimal value = bd(confidence);

        BigDecimal score = switch (state) {
            case "bullish" -> value;
            case "bearish" -> value.negate();
            default -> BigDecimal.ZERO;
        };

        return new RegimeResult(
            state,
            score,
            value,
            "Synthetic regime for unit testing."
        );
    }

    private MoversResult emptyMovers() {
        return new MoversResult(
            List.of(),
            List.of()
        );
    }

    private BigDecimal bd(String value) {
        return new BigDecimal(value);
    }
}
