package com.docsearch.controller;

import com.docsearch.model.request.DocumentRequest;
import com.docsearch.model.response.ApiResponse;
import com.docsearch.model.response.DocumentResponse;
import com.docsearch.service.DocumentService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@Slf4j
@RestController
@RequestMapping("/documents")
@RequiredArgsConstructor
public class DocumentController {

    private final DocumentService documentService;

    @PostMapping
    public ResponseEntity<ApiResponse<DocumentResponse>> indexDocument(
            @Valid @RequestBody DocumentRequest request,
            HttpServletRequest httpRequest) {
        var tenantId = resolveTenant(httpRequest);
        var response = documentService.indexDocument(tenantId, request);
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.success("Document indexed successfully", response));
    }

    @GetMapping("/{id}")
    public ResponseEntity<ApiResponse<DocumentResponse>> getDocument(
            @PathVariable String id,
            HttpServletRequest httpRequest) {
        var tenantId = resolveTenant(httpRequest);
        var response = documentService.getDocument(tenantId, id);
        return ResponseEntity.ok(ApiResponse.success(response));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<ApiResponse<Void>> deleteDocument(
            @PathVariable String id,
            HttpServletRequest httpRequest) {
        var tenantId = resolveTenant(httpRequest);
        documentService.deleteDocument(tenantId, id);
        return ResponseEntity.ok(ApiResponse.success("Document deleted successfully", null));
    }

    private String resolveTenant(HttpServletRequest request) {
        var attr = request.getAttribute("tenantId");
        if (attr != null) {
            return attr.toString();
        }
        var header = request.getHeader("X-Tenant-ID");
        if (header != null && !header.isBlank()) {
            return header.trim();
        }
        throw new IllegalArgumentException("X-Tenant-ID header is required");
    }
}
