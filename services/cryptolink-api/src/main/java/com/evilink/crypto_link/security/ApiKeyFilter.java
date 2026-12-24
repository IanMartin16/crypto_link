package com.evilink.crypto_link.security;

import com.evilink.crypto_link.metrics.ApiMetrics;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.dao.DataAccessException;
import java.util.Optional;

import java.io.IOException;

@Component
public class ApiKeyFilter extends OncePerRequestFilter {

  public static final String REQ_ATTR_API_KEY = "cryptolink.apiKey";
  public static final String REQ_ATTR_PLAN = "cryptolink.plan";
  public static final String REQ_ATTR_CONSUMER_CONTEXT = "cryptolink.consumerContext";

  public static final String REQ_ATTR_PLAN_LIMITS = "cryptolink.planLimits";

  private final LegacyAuthenticationService authentication;
  private final RateLimiter limiter;
  private final SseTokenService sseTokenService;
  private final ApiMetrics metrics;

  private static final Logger log = LoggerFactory.getLogger(ApiKeyFilter.class);

  public ApiKeyFilter(
      LegacyAuthenticationService authentication,
      RateLimiter limiter,
      SseTokenService sseTokenService,
      ApiMetrics metrics) {

    this.authentication = authentication;
    this.limiter = limiter;
    this.sseTokenService = sseTokenService;
    this.metrics = metrics;
  }

  @Override
  protected boolean shouldNotFilter(HttpServletRequest request) {
    String p = request.getRequestURI();

    // normaliza contextPath (por si Tomcat/railway mete prefijos)
    String ctx = request.getContextPath();
    if (ctx != null && !ctx.isBlank() && p.startsWith(ctx)) {
      p = p.substring(ctx.length());
    }

    return p.startsWith("/actuator")
        || p.equals("/error")
        || p.startsWith("/admin")
        || p.equals("/v1/ping")
        || p.equals("/v1/symbols")
        || p.equals("/v1/fiats")
        || p.equals("/v1/meta")
        || p.equals("/docs")
        || p.startsWith("/swagger-ui")
        || p.equals("/api-docs")
        || p.startsWith("/api-docs/")
        || p.startsWith("/v3/api-docs")
        || p.startsWith("/v1/billing")
        || p.startsWith("/v1/billing/checkout")
        || p.startsWith("/v1/snapshot")
        || p.startsWith("/api/health")
        || p.startsWith("/api/health/live")
        || p.startsWith("/api/health/ready")
        || p.startsWith("/stripe")
        || p.startsWith("/stripe/webhook");
  }

  @Override
  protected void doFilterInternal(
      HttpServletRequest request,
      HttpServletResponse response,
      FilterChain filterChain)
      throws ServletException, IOException {

    String path = request.getRequestURI();

    String ctx = request.getContextPath();

    if (ctx != null
        && !ctx.isBlank()
        && path.startsWith(ctx)) {

      path = path.substring(ctx.length());
    }

    String apiKey = request.getHeader("x-api-key");

    // 1. Resolve credential from SSE token

    if ((apiKey == null || apiKey.isBlank())
        && path.startsWith("/v1/stream/")) {

      String token = request.getParameter("token");

      var tokenContext = sseTokenService.resolve(token);

      if (tokenContext != null) {
        apiKey = tokenContext.apiKey;
      }
    }

    // 2. Resolve current authentication state

    Optional<LegacyAuthenticationService.Access> resolved;

    try {

      resolved = authentication.resolve(apiKey);

    } catch (DataAccessException ex) {

      metrics.incDenied("authentication_unavailable");

      log.warn(
          "Authentication unavailable path={} cause={}",
          path,
          ex.getClass().getSimpleName());

      writeJson(
          request,
          response,
          503,
          "Authentication unavailable");

      return;
    }

    if (resolved.isEmpty()) {

      metrics.incDenied("invalid_or_missing_key");

      writeJson(
          request,
          response,
          401,
          "Invalid or missing x-api-key");

      return;
    }

    var access = resolved.get();

    // 3. Restrict temporary compatibility to V1

    if (!access.isIdentityBacked()
        && !path.startsWith("/v1/")) {

      metrics.incDenied("legacy_access_not_allowed");

      writeJson(
          request,
          response,
          401,
          "Invalid or missing x-api-key");

      return;
    }

    String normalizedKey = apiKey.trim();

    ApiKeyStore.Plan plan = access.plan();

    PlanLimits limits = access.limits();

    // 4. Resolve rate limiting subject

    RateLimiter.Decision decision;

    if (access.isIdentityBacked()) {

      ConsumerContext consumer = access.consumerContext().orElseThrow();

      decision = limiter.checkConsumer(
          consumer.consumerId(),
          limits.requestsPerMinute());

    } else {

      decision = limiter.check(
          normalizedKey,
          limits.requestsPerMinute());
    }

    // 5. Preserve current response headers

    response.setHeader("X-Plan", plan.name());

    response.setHeader(
        "X-RateLimit-Limit",
        String.valueOf(decision.limit()));

    response.setHeader(
        "X-RateLimit-Remaining",
        String.valueOf(decision.remaining()));

    response.setHeader(
        "X-RateLimit-Reset",
        String.valueOf(decision.resetEpochSec()));

    response.setHeader(
        "X-RateLimit-Used",
        String.valueOf(decision.used()));

    if (!decision.allowed()) {

      long nowSec = System.currentTimeMillis() / 1000;

      long retryAfter = Math.max(
          1,
          decision.resetEpochSec() - nowSec);

      response.setHeader(
          "Retry-After",
          String.valueOf(retryAfter));

      metrics.incDenied("rate_limit");

      writeJson(
          request,
          response,
          429,
          "Rate limit exceeded");

      log.warn(
          "Rate limit exceeded path={} plan={}",
          path,
          plan.name());

      return;
    }

    // 6. Preserve controller compatibility

    request.setAttribute(
        REQ_ATTR_API_KEY,
        normalizedKey);

    request.setAttribute(
        REQ_ATTR_PLAN,
        plan);

    request.setAttribute(
        REQ_ATTR_PLAN_LIMITS,
        limits);

    access.consumerContext().ifPresent(
        consumer -> request.setAttribute(
            REQ_ATTR_CONSUMER_CONTEXT,
            consumer));

    // 7. Continue request processing

    metrics.incRequest(path, plan.name());

    filterChain.doFilter(request, response);
  }

  private void writeJson(HttpServletRequest req, HttpServletResponse res, int status, String error) throws IOException {
    String rid = (String) req.getAttribute("requestId"); // lo setea RequestIdFilter

    // ultra defensivo
    if (rid == null || rid.isBlank()) {
      rid = java.util.UUID.randomUUID().toString();
      req.setAttribute("requestId", rid);
    }

    // siempre reflejarlo en response
    if (res.getHeader("X-Request-Id") == null) {
      res.setHeader("X-Request-Id", rid);
    }

    res.setStatus(status);
    res.setContentType(MediaType.APPLICATION_JSON_VALUE);

    String safeMsg = (error == null) ? "Error" : error.replace("\"", "\\\"");
    res.getWriter().write(("""
         {"ok":false,"error":"%s","requestId":"%s"}
        """).formatted(safeMsg, rid));
  }

  // Para no loggear completa la apiKey
  private String safeKey(String apiKey) {
    if (apiKey == null)
      return "";
    if (apiKey.length() <= 6)
      return "***";
    return apiKey.substring(0, 3) + "***" + apiKey.substring(apiKey.length() - 3);
  }
}
