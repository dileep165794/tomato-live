package com.tomatolive.auth;

import com.tomatolive.common.ErrorWriter;
import com.tomatolive.common.RateLimitFilter;
import jakarta.servlet.DispatcherType;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

@Configuration
@EnableMethodSecurity
public class SecurityConfig {

    @Bean
    SecurityFilterChain filterChain(HttpSecurity http, JwtService jwt, ErrorWriter errors,
                                    StringRedisTemplate redis, RedisScript<Long> rateLimitScript,
                                    @Value("${app.rate-limit.enabled}") boolean rateLimit,
                                    @Value("${app.rate-limit.default-per-minute}") int defaultLimit,
                                    @Value("${app.rate-limit.location-per-minute}") int locationLimit,
                                    @Value("${app.rate-limit.webhook-per-minute}") int webhookLimit) throws Exception {
        http.csrf(AbstractHttpConfigurer::disable)
            .formLogin(AbstractHttpConfigurer::disable)
            .httpBasic(AbstractHttpConfigurer::disable)
            .logout(AbstractHttpConfigurer::disable)
            .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .authorizeHttpRequests(a -> a
                .dispatcherTypeMatchers(DispatcherType.ASYNC, DispatcherType.ERROR).permitAll()
                .requestMatchers("/api/eval/**", "/", "/api/auth/admin-token", "/api/auth/login", "/api/payments/webhook", "/api/metrics/dispatch",
                        "/docs", "/docs/**", "/swagger-ui/**", "/v3/api-docs/**",
                        "/actuator/health").permitAll()
                .anyRequest().authenticated())
            .exceptionHandling(e -> e
                .authenticationEntryPoint((req, res, ex) ->
                        errors.write(res, 401, "UNAUTHORIZED", "Missing or invalid bearer token"))
                .accessDeniedHandler((req, res, ex) ->
                        errors.write(res, 403, "FORBIDDEN", "You do not have access to this resource")))
            .addFilterBefore(new JwtAuthFilter(jwt), UsernamePasswordAuthenticationFilter.class)
            .addFilterAfter(new RateLimitFilter(redis, rateLimitScript, errors, rateLimit,
                    defaultLimit, locationLimit, webhookLimit), JwtAuthFilter.class);
        return http.build();
    }
}
