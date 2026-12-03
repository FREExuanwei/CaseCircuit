package com.casecircuit.common.infrastructure;

import java.io.IOException;
import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;

import com.casecircuit.common.web.AuthorizedStreamCompletion;
import com.casecircuit.identity.application.IdentityService;
import com.casecircuit.identity.application.SessionPrincipal;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.logout.SecurityContextLogoutHandler;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.csrf.CsrfFilter;
import org.springframework.security.web.csrf.CsrfTokenRepository;
import org.springframework.security.web.csrf.HttpSessionCsrfTokenRepository;
import org.springframework.security.web.csrf.MissingCsrfTokenException;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.HandlerExceptionResolver;

@Configuration(proxyBeanMethods = false)
public class SecurityConfiguration {
    @Bean
    SecurityContextRepository sessionContexts() {
        return new HttpSessionSecurityContextRepository();
    }

    @Bean
    CsrfTokenRepository csrfTokens() {
        return new HttpSessionCsrfTokenRepository();
    }

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http, Environment environment,
            @Qualifier("handlerExceptionResolver") HandlerExceptionResolver exceptionResolver,
            ObjectProvider<IdentityService> identityProvider, SecurityContextRepository contexts,
            CsrfTokenRepository csrfTokens) {
        var identities = identityProvider.getIfAvailable();
        http.securityContext(config -> config.securityContextRepository(contexts));
        http.csrf(config -> config.csrfTokenRepository(csrfTokens));
        if (identities != null) {
            Set<String> origins = Arrays.stream(environment.getProperty("casecircuit.allowed-origins",
                            "http://127.0.0.1:5173,http://127.0.0.1:4173").split(","))
                    .map(String::strip).filter(origin -> !origin.isEmpty()).collect(Collectors.toUnmodifiableSet());
            http.addFilterBefore(new SessionAndOriginFilter(identities, contexts, origins, exceptionResolver), CsrfFilter.class);
        }
        http.authorizeHttpRequests(registry -> {
            registry.requestMatchers(AuthorizedStreamCompletion::matches).permitAll();
            registry.requestMatchers(HttpMethod.GET, "/api/v1/health", "/actuator/health").permitAll();
            if (environment.acceptsProfiles(Profiles.of("dev"))) {
                registry.requestMatchers(HttpMethod.GET, "/v3/api-docs", "/v3/api-docs/**",
                        "/swagger-ui.html", "/swagger-ui/**").permitAll();
            }
            if (identities != null) {
                registry.requestMatchers(HttpMethod.GET, "/api/v1/auth/csrf", "/api/v1/auth/registration").permitAll();
                registry.requestMatchers(HttpMethod.POST, "/api/v1/auth/login", "/api/v1/auth/register").permitAll();
                registry.requestMatchers("/api/v1/auth/session", "/api/v1/auth/logout", "/api/v1/users/me",
                        "/api/v1/users/me/change-password", "/api/v1/tenants", "/api/v1/tenants/**",
                        "/api/v1/invitations/accept", "/api/v1/platform/**").authenticated();
            }
            registry.anyRequest().denyAll();
        });
        http.exceptionHandling(exceptions -> exceptions
                .authenticationEntryPoint((request, response, failure) ->
                        exceptionResolver.resolveException(request, response, null, failure))
                .accessDeniedHandler((request, response, failure) ->
                        exceptionResolver.resolveException(request, response, null, failure)));
        http.requestCache(cache -> cache.disable());
        http.logout(logout -> logout.disable());
        return http.build();
    }

    private static final class SessionAndOriginFilter extends OncePerRequestFilter {
        private final IdentityService identities;
        private final Set<String> origins;
        private final HandlerExceptionResolver errors;
        private final SecurityContextLogoutHandler logout = new SecurityContextLogoutHandler();

        SessionAndOriginFilter(IdentityService identities, SecurityContextRepository contexts, Set<String> origins,
                HandlerExceptionResolver errors) {
            this.identities = identities;
            this.origins = origins;
            this.errors = errors;
            this.logout.setSecurityContextRepository(contexts);
        }

        @Override
        protected boolean shouldNotFilter(HttpServletRequest request) {
            return !request.getServletPath().startsWith("/api/v1/");
        }

        @Override
        protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
                throws IOException, ServletException {
            if (!Set.of("GET", "HEAD", "OPTIONS", "TRACE").contains(request.getMethod())
                    && (request.getHeader("Origin") == null || !origins.contains(request.getHeader("Origin")))) {
                errors.resolveException(request, response, null, new MissingCsrfTokenException(null));
                return;
            }
            var authentication = SecurityContextHolder.getContext().getAuthentication();
            if (authentication != null && authentication.getPrincipal() instanceof SessionPrincipal principal) {
                try {
                    identities.session(principal);
                } catch (AuthenticationException failure) {
                    logout.logout(request, response, authentication);
                }
            }
            chain.doFilter(request, response);
        }
    }
}
