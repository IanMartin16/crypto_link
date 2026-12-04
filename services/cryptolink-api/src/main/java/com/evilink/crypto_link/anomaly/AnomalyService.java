package com.evilink.crypto_link.anomaly;

import com.evilink.crypto_link.momentum.MomentumService;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;

@Service
public class AnomalyService {

    private static final String VALID_SOURCE = "price-history-db";

    private static final double ANOMALY_THRESHOLD = 1.8;
    private static final double HIGH_THRESHOLD = 2.5;

    private final MomentumService momentumService;

    public AnomalyService(MomentumService momentumService) {
        this.momentumService = momentumService;
    }

    public AnomalyResult getAnomalies(
        List<String> symbols,
        String fiat
    ) {
        List<MomentumService.MomentumRow> momentum =
            momentumService.getMomentum(symbols, fiat);

        List<MomentumService.MomentumRow> usable = momentum.stream()
            .filter(m -> VALID_SOURCE.equalsIgnoreCase(m.source()))
            .toList();

        int total = momentum.size();
        int valid = usable.size();

        if (usable.isEmpty()) {
            return new AnomalyResult(
                List.of(),
                "Not enough valid recent history to evaluate anomalies."
            );
        }

        if (valid < 2) {
            return new AnomalyResult(
                List.of(),
                appendCoverage(
                    "At least two symbols with valid history are required "
                        + "for a group-relative anomaly comparison.",
                    valid,
                    total
                )
            );
        }

        double avgAbsChange = usable.stream()
            .mapToDouble(m -> Math.abs(m.changePct().doubleValue()))
            .average()
            .orElse(0.0);

        double avgScore = usable.stream()
            .mapToDouble(m -> m.score().doubleValue())
            .average()
            .orElse(0.0);

        List<AnomalyRow> anomalies = new ArrayList<>();

        for (MomentumService.MomentumRow m : usable) {

            double changePct = m.changePct().doubleValue();
            double absChange = Math.abs(changePct);
            double score = m.score().doubleValue();

            boolean unusualMove =
                avgAbsChange > 0
                    && absChange > avgAbsChange * ANOMALY_THRESHOLD;

            boolean unusualMomentum =
                avgScore > 0
                    && score > avgScore * ANOMALY_THRESHOLD;

            if (!unusualMove && !unusualMomentum) {
                continue;
            }

            double moveRatio =
                avgAbsChange > 0
                    ? absChange / avgAbsChange
                    : 0.0;

            double momentumRatio =
                avgScore > 0
                    ? score / avgScore
                    : 0.0;

            // Select the dimension responsible for the signal.
            // Preserve momentum preference when both ratios are equal.
            boolean isMomentum =
                unusualMomentum
                    && (!unusualMove || momentumRatio >= moveRatio);

            String type = isMomentum
                ? "momentum_spike"
                : "unusual_move";

            double signalScore = isMomentum
                ? momentumRatio
                : moveRatio;

            String severity = signalScore >= HIGH_THRESHOLD
                ? "high"
                : "medium";

            String detail = buildDetail(
                m.symbol(),
                isMomentum,
                severity,
                signalScore,
                changePct
            );

            anomalies.add(new AnomalyRow(
                m.symbol(),
                type,
                severity,
                round(signalScore),
                detail
            ));
        }

        String summary = appendCoverage(
            buildSummary(anomalies),
            valid,
            total
        );

        return new AnomalyResult(anomalies, summary);
    }

    /**
     * Describes the dimension that generated the anomaly.
     *
     * The score represents a multiple of the valid group average,
     * not a probability of risk or a historical anomaly.
     */
    private String buildDetail(
        String symbol,
        boolean isMomentum,
        String severity,
        double signalScore,
        double changePct
    ) {
        String multiple = round(signalScore)
            .stripTrailingZeros()
            .toPlainString() + "x";

        String dimension = isMomentum
            ? "momentum"
            : "absolute price variation";

        String direction = "";

        if (!isMomentum) {
            direction = changePct > 0
                ? " to the upside"
                : changePct < 0
                    ? " to the downside"
                    : "";
        }

        String intensity = "high".equals(severity)
            ? "sharply"
            : "clearly";

        return symbol
            + " is running " + intensity
            + " ahead of the group on "
            + dimension + direction
            + ", about " + multiple
            + " the group average.";
    }

    /**
     * Summarizes group-relative deviations without implying
     * historical abnormality or predictive capability.
     */
    private String buildSummary(List<AnomalyRow> anomalies) {

        if (anomalies.isEmpty()) {
            return "No significant deviations were detected "
                + "among the evaluated symbols.";
        }

        long high = anomalies.stream()
            .filter(a -> "high".equals(a.severity()))
            .count();

        int total = anomalies.size();

        String noun = total == 1 ? "signal" : "signals";

        if (high > 0) {

            String highNoun = high == 1
                ? "one standing out strongly"
                : high + " standing out strongly";

            return total + " " + noun
                + " above the group-relative anomaly threshold, with "
                + highNoun + ".";
        }

        return total + " " + noun
            + " above the group-relative anomaly threshold, "
            + "none classified as high.";
    }

    /**
     * Makes partial data coverage explicit without changing
     * the existing response contract.
     */
    private String appendCoverage(
        String summary,
        int valid,
        int total
    ) {
        if (valid == total) {
            return summary;
        }

        return summary
            + " Evaluated " + valid
            + " of " + total
            + " returned symbols with valid history.";
    }

    private BigDecimal round(double n) {
        return BigDecimal.valueOf(n)
            .setScale(2, RoundingMode.HALF_UP);
    }

    public record AnomalyRow(
        String symbol,
        String type,
        String severity,
        BigDecimal score,
        String detail
    ) {}

    public record AnomalyResult(
        List<AnomalyRow> anomalies,
        String summary
    ) {}
}