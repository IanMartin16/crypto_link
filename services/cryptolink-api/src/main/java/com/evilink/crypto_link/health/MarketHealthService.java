package com.evilink.crypto_link.health;

import com.evilink.crypto_link.anomaly.AnomalyService;
import com.evilink.crypto_link.momentum.MomentumService;
import com.evilink.crypto_link.regime.RegimeService;
import com.evilink.crypto_link.risk.RiskFlagService;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

@Service
public class MarketHealthService {

    private final RegimeService regimeService;
    private final MomentumService momentumService;
    private final RiskFlagService riskFlagService;
    private final AnomalyService anomalyService;

    public MarketHealthService(
        RegimeService regimeService,
        MomentumService momentumService,
        RiskFlagService riskFlagService,
        AnomalyService anomalyService
    ) {
        this.regimeService = regimeService;
        this.momentumService = momentumService;
        this.riskFlagService = riskFlagService;
        this.anomalyService = anomalyService;
    }

    /**
     * Salud sobre el universo activo (default honesto cuando no se pasan símbolos).
     * Reusa la MISMA definición de universo que el régimen (single source of truth).
     */

    private static final String VALID_SOURCE = "price-history-db";

    public MarketHealthResult getUniverseMarketHealth(String fiat) {
        List<String> universe = regimeService.activeUniverse(fiat);
        if (universe.isEmpty()) {
            return new MarketHealthResult("stable", 60, "No recent market data to read.");
        }
        return getMarketHealth(universe, fiat);
    }

    public MarketHealthResult getMarketHealth(List<String> symbols, String fiat) {
        var regime = regimeService.getRegime(symbols, fiat);
        var momentum = momentumService.getMomentum(symbols, fiat);
        var risk = riskFlagService.getRiskFlags(symbols, fiat);
        var anomalies = anomalyService.getAnomalies(symbols, fiat);

        int score = 100;

        // 1) Regime direction + confidence
        String regimeState = regime.state();
        double confidence = regime.confidence().doubleValue();

        if ("bearish".equalsIgnoreCase(regimeState)) {
            score -= 28;
        } else if ("mixed".equalsIgnoreCase(regimeState)) {
            score -= 12;
        } else if ("neutral".equalsIgnoreCase(regimeState)) {
            score -= 5;
        } else if ("bullish".equalsIgnoreCase(regimeState)) {
            score += 4;
        }

        if (confidence < 0.10) {
            score -= 25;
        } else if (confidence < 0.25) {
            score -= 15;
        } else if (confidence < 0.50) {
            score -= 8;
        }

        // 2) Momentum quality

        var validMomentum = momentum.stream()
            .filter(m -> VALID_SOURCE.equalsIgnoreCase(m.source()))
            .toList();

        long usefulMomentum = validMomentum.size();

        long lowMomentum = validMomentum.stream()
            .filter(m -> "low".equalsIgnoreCase(m.strength()))
            .count();

        if (usefulMomentum == 0) {
            score -= 20;
        } else if (lowMomentum == usefulMomentum) {
            score -= 15;
        }

        // 3) Risk flags
        long highRisk = risk.flags().stream()
            .filter(f -> "high".equalsIgnoreCase(f.severity()))
            .count();

        long mediumRisk = risk.flags().stream()
            .filter(f -> "medium".equalsIgnoreCase(f.severity()))
            .count();

        long lowRisk = risk.flags().stream()
            .filter(f -> "low".equalsIgnoreCase(f.severity()))
            .count();

        score -= (int) (highRisk * 18);
        score -= (int) (mediumRisk * 10);
        score -= (int) (lowRisk * 4);

        // 4) Group-relative anomaly rate.
        // Thresholds are heuristic, not statistical confidence levels.

        long anomalyCount = anomalies.anomalies().size();

        int n = Math.max(1, symbols.size());

        double anomalyRate = anomalyCount / (double) n;

        int anomalyPenalty = 0;

        if (anomalyRate >= 0.35) {
            anomalyPenalty = 20;
        } else if (anomalyRate >= 0.25) {
            anomalyPenalty = 10;
        } else if (anomalyRate >= 0.18) {
            anomalyPenalty = 4;
        }

        score -= anomalyPenalty;

        // Enforce the valid health score range (0-100).
        score = Math.max(0, Math.min(100, score));

        String state;
        if (score >= 75) {
            state = "healthy";
        } else if (score >= 55) {
            state = "stable";
        } else if (score >= 35) {
            state = "fragile";
        } else {
            state = "under_pressure";
        }

        // TEXTO RICO: nombra los factores REALES que movieron el score, en vez de
        // una frase fija por estado. El usuario ve POR QUÉ, no solo el veredicto.
        String summary = buildSummary(
            state, regimeState, confidence,
            usefulMomentum, lowMomentum,
            highRisk, mediumRisk, lowRisk,
            anomalyCount, anomalyPenalty
        );

        return new MarketHealthResult(state, score, summary);
    }

    /**
     * Summary que nombra los drivers reales del score. Recolecta los factores que
     * de verdad pesaron y arma una frase con ellos, en vez de un texto fijo.
     */
    
    private String buildSummary(
        String state,
        String regimeState,
        double confidence,
        long usefulMomentum,
        long lowMomentum,
        long highRisk,
        long mediumRisk,
        long lowRisk,
        long anomalyCount,
        int anomalyPenalty
    ) {
        String head = switch (state) {
            case "healthy" -> "Conditions look healthy";
            case "stable" -> "Conditions are stable";
            case "fragile" -> "Conditions look fragile";
            default -> "Conditions are under pressure";
        };

        List<String> drivers = new ArrayList<>();

        // 1) Regime contribution
        if ("bearish".equalsIgnoreCase(regimeState)) {
            drivers.add("a bearish regime");

        } else if ("mixed".equalsIgnoreCase(regimeState)) {
            drivers.add("a mixed regime");

        } else if ("neutral".equalsIgnoreCase(regimeState)) {
            drivers.add("a neutral regime");

        } else if ("bullish".equalsIgnoreCase(regimeState)) {
            drivers.add("a bullish regime");
        }

        // 2) Directional bias
        // Confidence measures directional strength,
        // not statistical confidence or data quality.

        if (confidence < 0.10) {
            drivers.add("very weak directional bias");

        } else if (confidence < 0.25) {
            drivers.add("weak directional bias");

        } else if (confidence < 0.50) {
            drivers.add("limited directional bias");
        }

        // 3) Momentum
        if (usefulMomentum == 0) {
            drivers.add("no usable momentum history");

        } else if (lowMomentum == usefulMomentum) {
            drivers.add("weak momentum across evaluated assets");
        }

        // 4) Risk flags
        if (highRisk > 0) {
            drivers.add(
                highRisk + " high-severity risk "
                + (highRisk == 1 ? "flag" : "flags")
            );
        }

        if (mediumRisk > 0) {
            drivers.add(
                mediumRisk + " medium-severity risk "
                + (mediumRisk == 1 ? "flag" : "flags")
            );
        }

        if (lowRisk > 0) {
            drivers.add(
                lowRisk + " low-severity risk "
                + (lowRisk == 1 ? "flag" : "flags")
            );
        }

        // 5) Anomalies that actually affected the score
        if (anomalyPenalty > 0) {
            drivers.add(
                anomalyCount + " group-relative "
                + (anomalyCount == 1 ? "anomaly" : "anomalies")
            );
        }

        String summary;

        if (drivers.isEmpty()) {
            summary = head
                + " — no score-reducing factors were identified.";
        } else {
            summary = head
                + " — reflecting "
                + joinReadable(drivers)
                + ".";
        }

        // Report anomalies below the penalty threshold
        // without presenting them as score drivers.
        if (anomalyCount > 0 && anomalyPenalty == 0) {
            summary += " Detected " + anomalyCount
                + " group-relative "
                + (anomalyCount == 1 ? "anomaly" : "anomalies")
                + " below the health penalty threshold.";
        }

        return summary;
    }


    /** Une una lista como "a", "a and b", "a, b and c". */
    private String joinReadable(List<String> parts) {
        int n = parts.size();
        if (n == 1) return parts.get(0);
        if (n == 2) return parts.get(0) + " and " + parts.get(1);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < n - 1; i++) {
            if (i > 0) sb.append(", ");
            sb.append(parts.get(i));
        }
        sb.append(" and ").append(parts.get(n - 1));
        return sb.toString();
    }

    public record MarketHealthResult(
        String state,
        int score,
        String summary
    ) {}
}
