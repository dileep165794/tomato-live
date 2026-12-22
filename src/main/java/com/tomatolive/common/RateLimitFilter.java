package com.tomatolive.common;

import com.tomatolive.auth.AuthUser;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;
import java.util.UUID;

/** Not a @Component: it is added to the security chain only, so it runs after authentication. */
public class RateLimitFilter extends OncePerRequestFilter {
    private static final Logger log = LoggerFactory.getLogger(RateLimitFilter.class);
    private static final long WINDOW_MILLIS = 60_000;

    private final StringRedisTemplate redis;
    private final RedisScript<Long> script;
    private final ErrorWriter errors;
    private final boolean enabled;
    private final int defaultLimit;
    private final int locationLimit;
    private final int webhookLimit;

    public RateLimitFilter(StringRedisTemplate redis, RedisScript<Long> script, ErrorWriter errors,
                           @Value("${app.rate-limit.enabled}") boolean enabled,
                           @Value("${app.rate-limit.default-per-minute}") int defaultLimit,
                           @Value("${app.rate-limit.location-per-minute}") int locationLimit,
                           @Value("${app.rate-limit.webhook-per-minute}") int webhookLimit) {
        this.redis = redis;
        this.script = script;
        this.errors = errors;
        this.enabled = enabled;
        this.defaultLimit = defaultLimit;
        this.locationLimit = locationLimit;
        this.webhookLimit = webhookLimit;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI();
        return !enabled || !path.startsWith("/api/") || path.startsWith("/api/eval/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String path = request.getRequestURI();
        String bucket = "api";
        int limit = defaultLimit;
        if (path.startsWith("/api/riders/") && path.endsWith("/location")) {
            bucket = "location";
            limit = locationLimit;
        } else if (path.equals("/api/payments/webhook")) {
            bucket = "webhook";
            limit = webhookLimit;
        }
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        String subject = auth != null && auth.getPrincipal() instanceof AuthUser user
                ? user.id().toString() : request.getRemoteAddr();

        long remaining;
        try {
            Long result = redis.execute(script, List.of("ratelimit:" + bucket + ":" + subject),
                    String.valueOf(System.currentTimeMillis()), String.valueOf(WINDOW_MILLIS),
                    String.valueOf(limit), UUID.randomUUID().toString());
            remaining = result == null ? limit : result;
        } catch (RuntimeException e) {
            log.warn("Rate limiter unavailable, allowing request: {}", e.getMessage());
            chain.doFilter(request, response);
            return;
        }
        response.setHeader("X-RateLimit-Limit", String.valueOf(limit));
        response.setHeader("X-RateLimit-Remaining", String.valueOf(Math.max(0, remaining)));
        if (remaining < 0) {
            response.setHeader("Retry-After", "60");
            errors.write(response, 429, "RATE_LIMITED", "Too many requests");
            return;
        }
        chain.doFilter(request, response);
    }
}
