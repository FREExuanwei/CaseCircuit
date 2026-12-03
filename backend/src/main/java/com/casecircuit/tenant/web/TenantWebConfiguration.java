package com.casecircuit.tenant.web;

import java.util.Map;
import java.util.HashSet;

import com.casecircuit.common.infrastructure.Input;
import com.casecircuit.common.infrastructure.PhaseTwoConfiguration;
import com.casecircuit.common.web.ApiFailure;
import com.casecircuit.common.web.AuthorizedStreamCompletion;
import com.casecircuit.tenant.application.TenantContext;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.web.servlet.AsyncHandlerInterceptor;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.HandlerMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration(proxyBeanMethods = false)
@Profile(PhaseTwoConfiguration.PROFILE)
class TenantWebConfiguration implements WebMvcConfigurer {
    private final TenantContext context;

    TenantWebConfiguration(TenantContext context) { this.context = context; }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new AsyncHandlerInterceptor() {
            @Override
            public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
                context.clear();
                if (AuthorizedStreamCompletion.matches(request)) return true;
                if (request.getAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE) instanceof Map<?, ?> path
                        && path.get("tenantId") instanceof String tenantId) {
                    context.bind(Input.uuid(tenantId));
                }
                return true;
            }

            @Override
            public void afterCompletion(HttpServletRequest request, HttpServletResponse response, Object handler, Exception error) {
                context.clear();
            }

            @Override
            public void afterConcurrentHandlingStarted(HttpServletRequest request, HttpServletResponse response, Object handler) {
                context.clear();
            }
        }).addPathPatterns("/api/v1/tenants/{tenantId}", "/api/v1/tenants/{tenantId}/**");
        registry.addInterceptor(new HandlerInterceptor() {
            @Override
            public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
                if (!(handler instanceof HandlerMethod method) || !request.getMethod().equals("GET")
                        || request.getParameterMap().isEmpty()) return true;
                var allowed = new HashSet<String>();
                for (var parameter : method.getMethodParameters()) {
                    var spec = parameter.getParameterAnnotation(RequestParam.class);
                    if (spec != null) allowed.add(spec.name().isEmpty() ? parameter.getParameterName() : spec.name());
                }
                for (var entry : request.getParameterMap().entrySet()) {
                    if (!allowed.contains(entry.getKey()) || entry.getValue().length != 1) {
                        throw ApiFailure.invalid("Use the documented query parameters once each.");
                    }
                }
                return true;
            }
        }).addPathPatterns("/api/v1/**").excludePathPatterns("/api/v1/health");
    }
}
