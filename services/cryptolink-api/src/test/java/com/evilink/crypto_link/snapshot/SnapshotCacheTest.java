
package com.evilink.crypto_link.snapshot;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class SnapshotCacheTest {

    private SnapshotCache snapshotCache;

    @BeforeEach
    void setUp() {
        snapshotCache = new SnapshotCache();
    }

    @Test
    void shouldReturnNullBeforeFirstRefresh() {

        assertNull(snapshotCache.get());
    }

    @Test
    void shouldPublishSnapshot() {

        Map<String, Object> snapshot = Map.of(
            "fiat", "USD",
            "marketMood", "bullish"
        );

        snapshotCache.set(snapshot);

        assertSame(snapshot, snapshotCache.get());
    }

    @Test
    void shouldReplacePreviousSnapshot() {

        Map<String, Object> previous = Map.of(
            "marketMood", "bullish"
        );

        Map<String, Object> current = Map.of(
            "marketMood", "bearish"
        );

        snapshotCache.set(previous);
        snapshotCache.set(current);

        assertSame(current, snapshotCache.get());

        assertEquals(
            "bearish",
            snapshotCache.get().get("marketMood")
        );
    }

    @Test
    void shouldPreservePreviouslyRetrievedSnapshot() {

        Map<String, Object> previous = Map.of(
            "marketMood", "bullish"
        );

        snapshotCache.set(previous);

        var retrieved = snapshotCache.get();

        snapshotCache.set(Map.of(
            "marketMood", "neutral"
        ));

        assertEquals(
            "bullish",
            retrieved.get("marketMood")
        );

        assertEquals(
            "neutral",
            snapshotCache.get().get("marketMood")
        );
    }
}
