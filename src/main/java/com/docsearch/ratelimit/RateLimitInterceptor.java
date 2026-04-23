package com.docsearch.ratelimit;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

@Slf4j
@Component
@RequiredArgsConstructor
public class RateLimitInterceptor implements HandlerInterceptor {

    private static final String TENANT_HEADER = "X-Tenant-ID";

    private final RateLimitService rateLimitService;

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler)
            throws Exception {
        var tenantId = resolveTenantId(request);
        request.setAttribute("tenantId", tenantId);

        if (!rateLimitService.isAllowed(tenantId)) {
            response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            response.setHeader("X-RateLimit-Limit", String.valueOf(rateLimitService.getLimit()));
            response.setHeader("X-RateLimit-Remaining", "0");
            response.setHeader("Retry-After", "60");
            response.getWriter().write(
                    "{\"success\":false,\"error\":\"Rate limit exceeded. Max "
                            + rateLimitService.getLimit() + " requests per minute.\"}"
            );
            return false;
        }

        response.setHeader("X-Tenant-ID", tenantId);
        response.setHeader("X-RateLimit-Limit", String.valueOf(rateLimitService.getLimit()));
        response.setHeader("X-RateLimit-Remaining",
                String.valueOf(rateLimitService.getRemainingRequests(tenantId)));

        return true;
    }

    private String resolveTenantId(HttpServletRequest request) {
        var header = request.getHeader(TENANT_HEADER);
        if (header != null && !header.isBlank()) {
            return header.trim();
        }

        var param = request.getParameter("tenant");
        if (param != null && !param.isBlank()) {
            return param.trim();
        }

        return "anonymous";
    }
}
