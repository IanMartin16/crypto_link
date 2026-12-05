
package com.evilink.crypto_link.snapshot;

import com.evilink.crypto_link.breadth.BreadthService;
import com.evilink.crypto_link.service.PriceService;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

@Component
public class SnapshotJob {

    private static final Logger log =
        LoggerFactory.getLogger(SnapshotJob.class);

    private final SnapshotCache snapshotCache;
    private final PriceService priceService;
    private final BreadthService breadthService;

    public SnapshotJob(
        SnapshotCache snapshotCache,
        PriceService priceService,
        BreadthService breadthService
    ) {
        this.snapshotCache = snapshotCache;
        this.priceService = priceService;
        this.breadthService = breadthService;
    }

    @Scheduled(fixedRate = 50_000)
    public void refresh() {

        PriceService.Result r =
            priceService.getPrices(
                List.of("BTC", "ETH"),
                "USD"
            );

        String mood = deriveMood();

        Map<String, Object> snapshot = Map.of(
            "asOf", r.ts,
            "provider", "price-history-db",
            "fiat", r.fiat,
            "source", "price-history-db",
            "marketMood", mood,
            "prices", r.prices
        );

        snapshotCache.set(snapshot);
    }

    /**
     * Market mood derived from market breadth.
     *
     * Uses the percentage of evaluated assets above
     * their moving average as a directional indicator.
     *
     * Neutral is preserved as a compatibility fallback
     * when breadth coverage is insufficient or unavailable.
     */
    private String deriveMood() {

        try {

            var b = breadthService.getBreadth("USD");

            if (b.movers() < 5) {
                return "neutral";
            }

            double pct = b.pctAbove().doubleValue();

            if (pct >= 60) {
                return "bullish";
            }

            if (pct <= 40) {
                return "bearish";
            }

            return "neutral";

        } catch (Exception e) {

            log.warn(
                "Unable to derive snapshot market mood from breadth",
                e
            );

            return "neutral";
        }
    }
}