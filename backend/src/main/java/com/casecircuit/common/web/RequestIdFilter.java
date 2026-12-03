package com.casecircuit.common.web;

import java.io.IOException;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class RequestIdFilter extends OncePerRequestFilter {

    private static final Logger LOG = LoggerFactory.getLogger(RequestIdFilter.class);
    private static final String REQUEST_ID_ATTR = RequestIdFilter.class.getName() + ".requestId";
    public static final String HEADER = "X-Request-Id";

    public static String getRequestId(HttpServletRequest request) {
        return (String) request.getAttribute(REQUEST_ID_ATTR);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String requestId = UUID.randomUUID().toString();
        long startedAt = System.nanoTime();
        request.setAttribute(REQUEST_ID_ATTR, requestId);
        response.setHeader(HEADER, requestId);
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");

        try (var scope = MDC.putCloseable("requestId", requestId)) {
            try {
                chain.doFilter(request, response);
            } finally {
                long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt);
                LOG.atDebug()
                        .addKeyValue("httpMethod", request.getMethod())
                        .addKeyValue("httpStatus", response.getStatus())
                        .addKeyValue("elapsedMs", elapsedMs)
                        .log("Completed HTTP request");
            }
        }
    }
}
