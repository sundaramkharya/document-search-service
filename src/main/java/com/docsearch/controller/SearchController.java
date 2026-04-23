package com.docsearch.controller;

import com.docsearch.model.response.ApiResponse;
import com.docsearch.model.response.SearchResult;
import com.docsearch.service.SearchService;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@Slf4j
@RestController
@RequestMapping("/search")
@RequiredArgsConstructor
public class SearchController {

    private final SearchService searchService;

    @GetMapping
    public ResponseEntity<ApiResponse<SearchResult>> search(
            @RequestParam("q") String query,
            @RequestParam(value = "tenant", required = false) String tenantParam,
            @RequestParam(value = "page", defaultValue = "0") int page,
            @RequestParam(value = "size", defaultValue = "10") int size,
            HttpServletRequest httpRequest) {
        if (query == null || query.isBlank()) {
            throw new IllegalArgumentException("Search query 'q' must not be blank");
        }
        if (page < 0) {
            throw new IllegalArgumentException("Page must be >= 0");
        }
        if (size < 1 || size > 100) {
            throw new IllegalArgumentException("Size must be between 1 and 100");
        }

        var tenantId = resolveTenant(httpRequest, tenantParam);
        var result = searchService.search(tenantId, query, page, size);
        return ResponseEntity.ok(ApiResponse.success(result));
    }

    private String resolveTenant(HttpServletRequest request, String tenantParam) {
        var attr = request.getAttribute("tenantId");
        if (attr != null && !"anonymous".equals(attr.toString())) {
            return attr.toString();
        }
        if (tenantParam != null && !tenantParam.isBlank()) {
            return tenantParam.trim();
        }
        var header = request.getHeader("X-Tenant-ID");
        if (header != null && !header.isBlank()) {
            return header.trim();
        }
        throw new IllegalArgumentException("Tenant ID required via X-Tenant-ID header or ?tenant= param");
    }
}
