package com.evilink.crypto_link.security;

import com.evilink.crypto_link.metrics.ApiMetrics;

import jakarta.servlet.FilterChain;

import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ApiKeyFilterTest {

    private static final String KEY = "cl_test_key";

    private final LegacyAuthenticationService authentication =
            mock(LegacyAuthenticationService.class);

    private final RateLimiter limiter =
            mock(RateLimiter.class);

    private final SseTokenService tokens =
            mock(SseTokenService.class);

    private final ApiMetrics metrics =
            mock(ApiMetrics.class);

    private final FilterChain chain =
            mock(FilterChain.class);

    private final ApiKeyFilter filter =
            new ApiKeyFilter(
                    authentication,
                    limiter,
                    tokens,
                    metrics
            );

    private LegacyAuthenticationService.Access access(
            ApiKeyStore.Plan plan,
            Optional<ConsumerContext> context) {

        var legacyAccess =
                new ConsumerContextService.LegacyAccess(
                        plan,
                        context);

        var limits = new EntitlementService()
                .resolveLegacy(legacyAccess)
                .orElseThrow();

        return new LegacyAuthenticationService.Access(
                plan,
                limits,
                context
        );
    }

    private ConsumerContext consumer(
            UUID consumerId,
            ApiKeyStore.Plan plan) {

        return new ConsumerContext(
                consumerId,
                UUID.randomUUID(),
                ConsumerType.EXTERNAL,
                plan,
                null
        );
    }

    private RateLimiter.Decision allowed(int limit) {

        return new RateLimiter.Decision(
                true,
                1,
                limit,
                Instant.now()
                        .getEpochSecond() + 60
        );
    }

    private MockHttpServletRequest request(
            String path,
            String apiKey) {

        var request = new MockHttpServletRequest(
                "GET",
                path
        );

        if (apiKey != null) {
            request.addHeader("x-api-key", apiKey);
        }

        return request;
    }

    private MockHttpServletResponse execute(
            MockHttpServletRequest request)
            throws Exception {

        var response = new MockHttpServletResponse();

        filter.doFilter(
                request,
                response,
                chain);

        return response;
    }

    @Test
    void shouldShareRateLimitAcrossConsumerCredentials()
            throws Exception {

        UUID consumerId = UUID.randomUUID();

        var first = consumer(
                consumerId,
                ApiKeyStore.Plan.PRO);

        var second = consumer(
                consumerId,
                ApiKeyStore.Plan.PRO);

        when(authentication.resolve("cl_first"))
                .thenReturn(Optional.of(
                        access(
                                ApiKeyStore.Plan.PRO,
                                Optional.of(first))));

        when(authentication.resolve("cl_second"))
                .thenReturn(Optional.of(
                        access(
                                ApiKeyStore.Plan.PRO,
                                Optional.of(second))));

        when(limiter.checkConsumer(consumerId, 1200))
                .thenReturn(allowed(1200));

        var firstRequest =
                request("/v1/me", "cl_first");

        var secondRequest =
                request("/v1/me", "cl_second");

        assertEquals(
                200,
                execute(firstRequest).getStatus());

        assertEquals(
                200,
                execute(secondRequest).getStatus());

        verify(limiter, times(2))
                .checkConsumer(consumerId, 1200);

        verify(limiter, never())
                .check(anyString(), anyInt());

        assertSame(
                first,
                firstRequest.getAttribute(
                        ApiKeyFilter.REQ_ATTR_CONSUMER_CONTEXT));
    }

    @Test
    void shouldPreserveLegacyRateLimiting()
            throws Exception {

        when(authentication.resolve(KEY))
                .thenReturn(Optional.of(
                        access(
                                ApiKeyStore.Plan.BUSINESS,
                                Optional.empty())));

        when(limiter.check(KEY, 600))
                .thenReturn(allowed(600));

        var request = request("/v1/me", KEY);

        var response = execute(request);

        assertEquals(200, response.getStatus());

        assertEquals(
                "BUSINESS",
                response.getHeader("X-Plan"));

        assertNull(
                request.getAttribute(
                        ApiKeyFilter.REQ_ATTR_CONSUMER_CONTEXT));

        verify(limiter).check(KEY, 600);

        verify(limiter, never())
                .checkConsumer(any(), anyInt());
    }

    @Test
    void shouldRejectPendingLegacyAccessOutsideV1()
            throws Exception {

        when(authentication.resolve(KEY))
                .thenReturn(Optional.of(
                        access(
                                ApiKeyStore.Plan.PRO,
                                Optional.empty())));

        var response = execute(
                request("/v3/prices", KEY));

        assertEquals(401, response.getStatus());

        verifyNoInteractions(limiter, chain);
    }

    @Test
    void shouldRejectMissingOrUnknownCredentials()
            throws Exception {

        when(authentication.resolve(null))
                .thenReturn(Optional.empty());

        when(authentication.resolve(KEY))
                .thenReturn(Optional.empty());

        assertEquals(
                401,
                execute(
                        request("/v1/me", null))
                        .getStatus());

        assertEquals(
                401,
                execute(
                        request("/v1/me", KEY))
                        .getStatus());

        verifyNoInteractions(limiter, chain);
    }

    @Test
    void shouldReturn503WhenDatabaseIsUnavailable()
            throws Exception {

        when(authentication.resolve(KEY))
                .thenThrow(
                        new DataAccessResourceFailureException(
                                "Database unavailable"));

        var response = execute(
                request("/v1/me", KEY));

        assertEquals(503, response.getStatus());

        assertTrue(
                response.getContentAsString()
                        .contains("Authentication unavailable"));

        verify(metrics)
                .incDenied("authentication_unavailable");

        verifyNoInteractions(limiter, chain);
    }

    @Test
    void shouldReturnRateLimitHeadersAnd429()
            throws Exception {

        UUID consumerId = UUID.randomUUID();

        var context = consumer(
                consumerId,
                ApiKeyStore.Plan.FREE);

        when(authentication.resolve(KEY))
                .thenReturn(Optional.of(
                        access(
                                ApiKeyStore.Plan.FREE,
                                Optional.of(context))));

        when(limiter.checkConsumer(consumerId, 60))
                .thenReturn(
                        new RateLimiter.Decision(
                                false,
                                61,
                                60,
                                Instant.now()
                                        .getEpochSecond() + 30));

        var response = execute(
                request("/v1/me", KEY));

        assertEquals(429, response.getStatus());

        assertEquals(
                "FREE",
                response.getHeader("X-Plan"));

        assertEquals(
                "60",
                response.getHeader("X-RateLimit-Limit"));

        assertEquals(
                "0",
                response.getHeader("X-RateLimit-Remaining"));

        assertNotNull(
                response.getHeader("Retry-After"));

        verifyNoInteractions(chain);
    }

    @Test
    void shouldRevalidateCurrentPlanForSseToken()
            throws Exception {

        UUID consumerId = UUID.randomUUID();

        var context = consumer(
                consumerId,
                ApiKeyStore.Plan.BUSINESS);

        // Token originally issued under PRO.
        when(tokens.resolve("test-token"))
                .thenReturn(
                        new SseTokenService.Ctx(
                                KEY,
                                ApiKeyStore.Plan.PRO,
                                Instant.now()
                                        .getEpochSecond() + 180));

        // Current authenticated plan is BUSINESS.
        when(authentication.resolve(KEY))
                .thenReturn(Optional.of(
                        access(
                                ApiKeyStore.Plan.BUSINESS,
                                Optional.of(context))));

        when(limiter.checkConsumer(consumerId, 600))
                .thenReturn(allowed(600));

        var request = request(
                "/v1/stream/prices",
                null);

        request.setParameter(
                "token",
                "test-token");

        var response = execute(request);

        assertEquals(200, response.getStatus());

        assertEquals(
                "BUSINESS",
                response.getHeader("X-Plan"));

        verify(limiter)
                .checkConsumer(consumerId, 600);
    }

    @Test
    void shouldRejectSseTokenForRevokedCredential()
            throws Exception {

        when(tokens.resolve("test-token"))
                .thenReturn(
                        new SseTokenService.Ctx(
                                KEY,
                                ApiKeyStore.Plan.PRO,
                                Instant.now()
                                        .getEpochSecond() + 180));

        when(authentication.resolve(KEY))
                .thenReturn(Optional.empty());

        var request = request(
                "/v1/stream/prices",
                null);

        request.setParameter(
                "token",
                "test-token");

        var response = execute(request);

        assertEquals(401, response.getStatus());

        verifyNoInteractions(limiter, chain);
    }

    @Test
    void shouldPreservePublicSnapshotAccess()
            throws Exception {

        var request = request(
                "/v1/snapshot",
                null);

        var response = execute(request);

        assertEquals(200, response.getStatus());

        verify(chain).doFilter(request, response);

        verifyNoInteractions(authentication, limiter);
    }
}