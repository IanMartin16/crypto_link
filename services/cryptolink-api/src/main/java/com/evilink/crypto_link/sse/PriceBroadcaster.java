package com.evilink.crypto_link.sse;

import com.evilink.crypto_link.security.ApiKeyStore;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.time.OffsetDateTime;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;

import org.springframework.dao.DataAccessException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@Component
public class PriceBroadcaster {

  private final ApiKeyStore store;

  public PriceBroadcaster(ApiKeyStore store) {
    this.store = store;
  }

  private static final Logger log =
        LoggerFactory.getLogger(PriceBroadcaster.class);

  public static class Subscription {
    public final SseEmitter emitter;
    public final Set<String> symbols;
    public final String fiat;

    public Subscription(SseEmitter emitter, Set<String> symbols, String fiat) {
      this.emitter = emitter;
      this.symbols = symbols;
      this.fiat = fiat;
    }
  }

  // apiKey -> subs
  private final ConcurrentHashMap<String, CopyOnWriteArrayList<Subscription>> byKey = new ConcurrentHashMap<>();

  public SseEmitter subscribe(
        String apiKey,
        List<String> symbols,
        String fiat)
        throws TooManyConnectionsException {

    if (apiKey == null || apiKey.isBlank()) {
        throw new ResponseStatusException(
                HttpStatus.UNAUTHORIZED,
                "Unauthorized"
        );
    }

    String key = apiKey.trim();

    // Always resolve the current plan

    ApiKeyStore.Plan plan = store.resolvePlan(key)
            .orElseThrow(() ->
                    new ResponseStatusException(
                            HttpStatus.UNAUTHORIZED,
                            "Unauthorized"
                    )
            );

    int limit = plan.sseConnections;

    if (limit <= 0) {
        throw new TooManyConnectionsException(limit);
    }

    // Normalize requested symbols

    Set<String> symSet = new LinkedHashSet<>();

    if (symbols != null) {

        for (String symbol : symbols) {

            if (symbol != null && !symbol.isBlank()) {

                symSet.add(
                        symbol.trim()
                                .toUpperCase(Locale.ROOT)
                );
            }
        }
    }

    if (symSet.isEmpty()) {
        symSet.addAll(List.of("BTC", "ETH"));
    }

    if (symSet.size() > plan.maxSymbols) {

        throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                "Symbol limit exceeded"
        );
    }

    String fiatUpper =
            fiat == null || fiat.isBlank()
                    ? "USD"
                    : fiat.trim().toUpperCase(Locale.ROOT);

    SseEmitter emitter = new SseEmitter(0L);

    Subscription sub = new Subscription(
            emitter,
            Collections.unmodifiableSet(symSet),
            fiatUpper
    );

    // Register cleanup callbacks

    Runnable cleanup = () -> removeSub(key, sub);

    emitter.onCompletion(cleanup);
    emitter.onTimeout(cleanup);
    emitter.onError(error -> cleanup.run());

    // Atomic subscription admission

    AtomicBoolean admitted = new AtomicBoolean(false);

    byKey.compute(key, (ignored, existing) -> {

        var subscriptions = existing == null
                ? new CopyOnWriteArrayList<Subscription>()
                : existing;

        if (subscriptions.size() >= limit) {
            return subscriptions;
        }

        subscriptions.add(sub);

        admitted.set(true);

        return subscriptions;
    });

    if (!admitted.get()) {
        throw new TooManyConnectionsException(limit);
    }

    // Initial event

    try {

        emitter.send(
                SseEmitter.event()
                        .name("hello")
                        .data(Map.of(
                                "ok", true,
                                "plan", plan.name(),
                                "fiat", sub.fiat,
                                "symbols", sub.symbols,
                                "ts", OffsetDateTime.now()
                                        .toString()
                        ))
        );

    } catch (IOException | IllegalStateException ex) {

        removeSub(key, sub);
    }

    return emitter;
  }

  private void removeSub(
        String apiKey,
        Subscription sub) {

    byKey.computeIfPresent(
            apiKey,
            (key, subscriptions) -> {

                subscriptions.remove(sub);

                return subscriptions.isEmpty()
                        ? null
                        : subscriptions;
            }
    );
  }

  private void closeSubscription(
          String apiKey,
          Subscription sub) {

      removeSub(apiKey, sub);

      try {
          sub.emitter.complete();

      } catch (IllegalStateException ignored) {
          // Emitter already completed
      }
  }

  /** Para el poller: qué piden los clientes ahorita (para optimizar llamadas) */
  public Map<String, Set<String>> snapshotRequested() {
    Map<String, Set<String>> out = new HashMap<>();

    for (var entry : byKey.entrySet()) {
      for (Subscription sub : entry.getValue()) {
        if (sub == null) continue;
        out.computeIfAbsent(sub.fiat, k -> new LinkedHashSet<>()).addAll(sub.symbols);
      }
    }
    return out;
  }

  /** Broadcast ya con (fiat + precios) y aquí filtramos por cliente */
  public void broadcastPrices(String fiat, Map<String, Object> payload, Map<String, ?> pricesBySymbol) {
    String F = fiat.toUpperCase();

    for (var entry : byKey.entrySet()) {
      String apiKey = entry.getKey();
      CopyOnWriteArrayList<Subscription> subs = entry.getValue();

      for (Subscription sub : subs) {
        if (!sub.fiat.equalsIgnoreCase(F)) continue;

        // filtra solo símbolos que pidió ese cliente
        Map<String, Object> filtered = new LinkedHashMap<>();
        for (String s : sub.symbols) {
          Object v = pricesBySymbol.get(s);
          if (v != null) filtered.put(s, v);
        }

        try {
          sub.emitter.send(SseEmitter.event().name("price").data(Map.of(
            "ts", payload.get("ts"),
            "fiat", payload.get("fiat"),
            "source", payload.get("source"),
            "prices", filtered
          )));
        } catch (IOException | IllegalStateException ex) {
          // ✅ cleanup completo
          removeSub(apiKey, sub);
        }
      }
    }
  }

  /** Keepalive automático (Railway/edge proxies lo agradecen) */
  @Scheduled(fixedRateString = "${cryptolink.sse.keepalive-ms:25000}")
  public void keepAlive() {
    broadcastPing();
  }

  public void broadcastPing() {

      for (var entry : byKey.entrySet()) {

          String apiKey = entry.getKey();

          List<Subscription> subscriptions =
                  List.copyOf(entry.getValue());

          if (subscriptions.isEmpty()) {
              continue;
          }

          ApiKeyStore.Plan plan;

          try {

              plan = store.resolvePlan(apiKey)
                      .orElse(null);

          } catch (DataAccessException ex) {

              log.warn(
                      "SSE credential revalidation failed: {}",
                      ex.getClass().getSimpleName()
              );

              plan = null;
          }

          // Revoked, expired or no longer authorized

          if (plan == null
                  || plan.sseConnections <= 0
                  || subscriptions.size()
                          > plan.sseConnections) {

              for (Subscription sub : subscriptions) {

                  closeSubscription(apiKey, sub);
              }

              continue;
          }

          for (Subscription sub : subscriptions) {

              // Validate symbol limits after plan changes

              if (sub.symbols.size() > plan.maxSymbols) {

                  closeSubscription(apiKey, sub);

                  continue;
              }

              try {

                  sub.emitter.send(
                          SseEmitter.event()
                                  .name("ping")
                                  .data(Map.of(
                                          "ok", true,
                                          "ts", OffsetDateTime.now()
                                                  .toString()
                                  ))
                  );

              } catch (IOException | IllegalStateException ex) {

                  removeSub(apiKey, sub);
              }
          }
      }
  }

  public static class TooManyConnectionsException extends Exception {
    public final int max;
    public TooManyConnectionsException(int max) { this.max = max; }
  }

  public int activeConnections() {
    return byKey.values().stream().mapToInt(List::size).sum();
  }
}
