
package com.evilink.crypto_link.health;

import com.evilink.crypto_link.anomaly.AnomalyService;
import com.evilink.crypto_link.anomaly.AnomalyService.AnomalyResult;
import com.evilink.crypto_link.anomaly.AnomalyService.AnomalyRow;

import com.evilink.crypto_link.momentum.MomentumService;
import com.evilink.crypto_link.momentum.MomentumService.MomentumRow;

import com.evilink.crypto_link.regime.RegimeService;
import com.evilink.crypto_link.regime.RegimeService.RegimeResult;

import com.evilink.crypto_link.risk.RiskFlagService;
import com.evilink.crypto_link.risk.RiskFlagService.RiskFlagsResult;
import com.evilink.crypto_link.risk.RiskFlagService.RiskFlag;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class MarketHealthServiceTest {

    private static final String FIAT = "USD";

    private static final String VALID_SOURCE =
        "price-history-db";

    private static final List<String> SYMBOLS =
        List.of("BTC", "ETH", "SOL", "BNB", "XRP");

    private RegimeService regimeService;
    private MomentumService momentumService;
    private RiskFlagService riskFlagService;
    private AnomalyService anomalyService;

    private MarketHealthService marketHealthService;

    private RiskFlag riskFlag(
    String code,
    String severity
) {
    return new RiskFlag(
        code,
        severity,
        "Synthetic risk flag",
        "Synthetic risk flag for unit testing."
    );
}

private void stubRiskFlags(List<RiskFlag> flags) {

    when(riskFlagService.getRiskFlags(SYMBOLS, FIAT))
        .thenReturn(
            new RiskFlagsResult(
                flags,
                "Synthetic risk evaluation."
            )
        );
}

    @BeforeEach
    void setUp() {

        regimeService = mock(RegimeService.class);
        momentumService = mock(MomentumService.class);
        riskFlagService = mock(RiskFlagService.class);
        anomalyService = mock(AnomalyService.class);

        marketHealthService = new MarketHealthService(
            regimeService,
            momentumService,
            riskFlagService,
            anomalyService
        );
    }

    // 01 - Empty active universe

    @Test
    void shouldPreserveFallbackWhenUniverseIsEmpty() {

        when(regimeService.activeUniverse(FIAT))
            .thenReturn(List.of());

        var result =
            marketHealthService.getUniverseMarketHealth(FIAT);

        assertEquals("stable", result.state());
        assertEquals(60, result.score());

        assertTrue(result.summary().contains(
            "No recent market data"
        ));

        verify(regimeService).activeUniverse(FIAT);

        verifyNoInteractions(
            momentumService,
            riskFlagService,
            anomalyService
        );
    }

    // 02 - Active universe delegation

    @Test
    void shouldEvaluateTheActiveRegimeUniverse() {

        when(regimeService.activeUniverse(FIAT))
            .thenReturn(SYMBOLS);

        stub(
            SYMBOLS,
            regime("bullish", "0.65"),
            List.of(validMomentum("BTC", "high")),
            List.of()
        );

        var result =
            marketHealthService.getUniverseMarketHealth(FIAT);

        assertEquals("healthy", result.state());
        assertEquals(100, result.score());

        verify(regimeService).activeUniverse(FIAT);
        verify(regimeService).getRegime(SYMBOLS, FIAT);
        verify(momentumService).getMomentum(SYMBOLS, FIAT);
        verify(riskFlagService).getRiskFlags(SYMBOLS, FIAT);
        verify(anomalyService).getAnomalies(SYMBOLS, FIAT);
    }

    // 03 - Healthy conditions and score ceiling

    @Test
    void shouldCapHealthyScoreAtOneHundred() {

        var result = evaluate(
            SYMBOLS,
            regime("bullish", "0.65"),
            List.of(validMomentum("BTC", "high")),
            List.of()
        );

        assertEquals(100, result.score());
        assertEquals("healthy", result.state());
    }

    // 04 - Invalid momentum sources

    @Test
    void shouldExcludeInvalidMomentumSources() {

        var result = evaluate(
            SYMBOLS,
            regime("bullish", "0.65"),
            List.of(
                momentum("BTC", "high", "invalid-series"),
                momentum("ETH", "high", "insufficient-history"),
                momentum("SOL", "high", "external-provider")
            ),
            List.of()
        );

        // 100 + 4 - 20 = 84

        assertEquals(84, result.score());

        assertTrue(result.summary().contains(
            "no usable momentum history"
        ));
    }

    // 05 - Mixed data coverage

    @Test
    void shouldCalculateMomentumPenaltyUsingOnlyValidRows() {

        var result = evaluate(
            SYMBOLS,
            regime("bullish", "0.65"),
            List.of(
                validMomentum("BTC", "low"),
                momentum("ETH", "high", "invalid-series")
            ),
            List.of()
        );

        // 100 + 4 - 15 = 89

        assertEquals(89, result.score());

        assertTrue(result.summary().contains(
            "weak momentum across evaluated assets"
        ));
    }

    // 06 - Directional bias semantics

    @Test
    void shouldDescribeWeakDirectionalBiasCorrectly() {

        var result = evaluate(
            SYMBOLS,
            regime("neutral", "0.05"),
            List.of(validMomentum("BTC", "medium")),
            List.of()
        );

        // 100 - 5 - 25 = 70

        assertEquals(70, result.score());
        assertEquals("stable", result.state());

        assertTrue(result.summary().contains(
            "a neutral regime"
        ));

        assertTrue(result.summary().contains(
            "very weak directional bias"
        ));

        assertFalse(result.summary().contains(
            "low read confidence"
        ));
    }

    // 07 - Anomalies below penalty threshold

    @Test
    void shouldReportAnomaliesWithoutFalsePenaltyAttribution() {

        List<String> symbols = universe(25);

        var result = evaluate(
            symbols,
            regime("bullish", "0.65"),
            List.of(validMomentum("SYM0", "high")),
            anomalies(3)
        );

        // 3 / 25 = 12%
        // No anomaly penalty.

        assertEquals(100, result.score());

        assertTrue(result.summary().contains(
            "Detected 3 group-relative anomalies "
            + "below the health penalty threshold"
        ));
    }

    // 08 - Anomaly penalty of four points

    @Test
    void shouldApplyFourPointAnomalyPenalty() {

        List<String> symbols = universe(25);

        var result = evaluate(
            symbols,
            regime("neutral", "0.65"),
            List.of(validMomentum("SYM0", "high")),
            anomalies(5)
        );

        // 5 / 25 = 20%
        // 100 - 5 - 4 = 91

        assertEquals(91, result.score());

        assertTrue(result.summary().contains(
            "5 group-relative anomalies"
        ));

        assertFalse(result.summary().contains(
            "below the health penalty threshold"
        ));
    }

    // 09 - Anomaly penalty of ten points

    @Test
    void shouldApplyTenPointAnomalyPenalty() {

        List<String> symbols = universe(25);

        var result = evaluate(
            symbols,
            regime("neutral", "0.65"),
            List.of(validMomentum("SYM0", "high")),
            anomalies(7)
        );

        // 7 / 25 = 28%
        // 100 - 5 - 10 = 85

        assertEquals(85, result.score());
    }

    // 10 - Anomaly penalty of twenty points

    @Test
    void shouldApplyTwentyPointAnomalyPenalty() {

        List<String> symbols = universe(25);

        var result = evaluate(
            symbols,
            regime("neutral", "0.65"),
            List.of(validMomentum("SYM0", "high")),
            anomalies(9)
        );

        // 9 / 25 = 36%
        // 100 - 5 - 20 = 75

        assertEquals(75, result.score());
        assertEquals("healthy", result.state());
    }

    // 11 - Fragile market

    @Test
    void shouldClassifyFragileConditions() {

        var result = evaluate(
            SYMBOLS,
            regime("bearish", "0.40"),
            List.of(validMomentum("BTC", "low")),
            List.of()
        );

        // 100 - 28 - 8 - 15 = 49

        assertEquals(49, result.score());
        assertEquals("fragile", result.state());

        assertTrue(result.summary().contains(
            "limited directional bias"
        ));
    }

    // 12 - Market under pressure

    @Test
    void shouldClassifyConditionsUnderPressure() {

        var result = evaluate(
            SYMBOLS,
            regime("bearish", "0.05"),
            List.of(validMomentum("BTC", "low")),
            List.of()
        );

        // 100 - 28 - 25 - 15 = 32

        assertEquals(32, result.score());
        assertEquals("under_pressure", result.state());
    }

    // Helpers

    private MarketHealthService.MarketHealthResult evaluate(
        List<String> symbols,
        RegimeResult regime,
        List<MomentumRow> momentum,
        List<AnomalyRow> anomalies
    ) {
        stub(symbols, regime, momentum, anomalies);

        return marketHealthService.getMarketHealth(
            symbols, FIAT
        );
    }

    private void stub(
        List<String> symbols,
        RegimeResult regime,
        List<MomentumRow> momentum,
        List<AnomalyRow> anomalies
    ) {
        when(regimeService.getRegime(symbols, FIAT))
            .thenReturn(regime);

        when(momentumService.getMomentum(symbols, FIAT))
            .thenReturn(momentum);

        when(riskFlagService.getRiskFlags(symbols, FIAT))
            .thenReturn(
                new RiskFlagsResult(
                    List.of(),
                    "No risk flags."
                )
            );

        when(anomalyService.getAnomalies(symbols, FIAT))
            .thenReturn(
                new AnomalyResult(
                    anomalies,
                    "Synthetic anomaly result."
                )
            );
    }

    private RegimeResult regime(
        String state,
        String confidence
    ) {
        BigDecimal value = new BigDecimal(confidence);

        BigDecimal score = switch (state) {
            case "bullish" -> value;
            case "bearish" -> value.negate();
            default -> BigDecimal.ZERO;
        };

        return new RegimeResult(
            state,
            score,
            value,
            "Synthetic regime."
        );
    }

    private MomentumRow validMomentum(
        String symbol,
        String strength
    ) {
        return momentum(symbol, strength, VALID_SOURCE);
    }

    private MomentumRow momentum(
        String symbol,
        String strength,
        String source
    ) {
        BigDecimal score = switch (strength) {
            case "high" -> new BigDecimal("1.50");
            case "medium" -> new BigDecimal("0.50");
            default -> new BigDecimal("0.10");
        };

        return new MomentumRow(
            symbol,
            "up",
            new BigDecimal("2.00"),
            strength,
            score,
            new BigDecimal("0.000008390"),
            source
        );
    }

    private List<String> universe(int size) {

        List<String> symbols = new ArrayList<>();

        for (int i = 0; i < size; i++) {
            symbols.add("SYM" + i);
        }

        return symbols;
    }

    private List<AnomalyRow> anomalies(int count) {

        List<AnomalyRow> result = new ArrayList<>();

        for (int i = 0; i < count; i++) {

            result.add(
                new AnomalyRow(
                    "SYM" + i,
                    "unusual_move",
                    "medium",
                    new BigDecimal("2.10"),
                    "Synthetic anomaly."
                )
            );
        }

        return result;
    }
    
// ---------------------------------------------------------
// 13 - High-severity risk flag
// ---------------------------------------------------------

@Test
void shouldApplyHighSeverityRiskPenalty() {

    stub(
        SYMBOLS,
        regime("neutral", "0.65"),
        List.of(validMomentum("BTC", "high")),
        List.of()
    );

    stubRiskFlags(List.of(
        riskFlag("test_high_risk", "high")
    ));

    var result = marketHealthService.getMarketHealth(
        SYMBOLS, FIAT
    );

    // 100 - 5 - 18 = 77

    assertEquals(77, result.score());
    assertEquals("healthy", result.state());

    assertTrue(result.summary().contains(
        "1 high-severity risk flag"
    ));
}

// ---------------------------------------------------------
// 14 - Medium-severity risk flag
// ---------------------------------------------------------

@Test
void shouldApplyMediumSeverityRiskPenalty() {

    stub(
        SYMBOLS,
        regime("neutral", "0.65"),
        List.of(validMomentum("BTC", "high")),
        List.of()
    );

    stubRiskFlags(List.of(
        riskFlag("test_medium_risk", "medium")
    ));

    var result = marketHealthService.getMarketHealth(
        SYMBOLS, FIAT
    );

    // 100 - 5 - 10 = 85

    assertEquals(85, result.score());
    assertEquals("healthy", result.state());

    assertTrue(result.summary().contains(
        "1 medium-severity risk flag"
    ));
}

// ---------------------------------------------------------
// 15 - Low-severity risk flag
// ---------------------------------------------------------

@Test
void shouldApplyLowSeverityRiskPenalty() {

    stub(
        SYMBOLS,
        regime("neutral", "0.65"),
        List.of(validMomentum("BTC", "high")),
        List.of()
    );

    stubRiskFlags(List.of(
        riskFlag("test_low_risk", "low")
    ));

    var result = marketHealthService.getMarketHealth(
        SYMBOLS, FIAT
    );

    // 100 - 5 - 4 = 91

    assertEquals(91, result.score());
    assertEquals("healthy", result.state());

    assertTrue(result.summary().contains(
        "1 low-severity risk flag"
    ));
}

// ---------------------------------------------------------
// 16 - Score floor and cumulative risk penalties
// ---------------------------------------------------------

@Test
void shouldClampScoreToZeroWhenPenaltiesAccumulate() {

    stub(
        SYMBOLS,
        regime("bearish", "0.05"),
        List.of(validMomentum("BTC", "low")),
        List.of()
    );

    stubRiskFlags(List.of(
        riskFlag("test_high_risk_1", "high"),
        riskFlag("test_high_risk_2", "high"),
        riskFlag("test_medium_risk", "medium"),
        riskFlag("test_low_risk", "low")
    ));

    var result = marketHealthService.getMarketHealth(
        SYMBOLS, FIAT
    );

    // Base:             100
    // Bearish regime:   -28
    // Directional bias: -25
    // Weak momentum:    -15
    // High flags:       -36
    // Medium flag:      -10
    // Low flag:          -4
    // Raw score:        -18
    // Normalized score:   0

    assertEquals(0, result.score());
    assertEquals("under_pressure", result.state());

    assertTrue(result.summary().contains(
        "2 high-severity risk flags"
    ));

    assertTrue(result.summary().contains(
        "1 medium-severity risk flag"
    ));

    assertTrue(result.summary().contains(
        "1 low-severity risk flag"
    ));
}
}
