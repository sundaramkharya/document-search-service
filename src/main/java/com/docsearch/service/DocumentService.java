package com.docsearch.service;

import com.docsearch.exception.DocumentNotFoundException;
import com.docsearch.model.document.DocumentMetadata;
import com.docsearch.model.request.DocumentRequest;
import com.docsearch.model.response.DocumentResponse;
import com.docsearch.repository.DocumentMetadataRepository;
import com.docsearch.repository.DocumentSearchRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class DocumentService {

    private final DocumentSearchRepository documentSearchRepository;
    private final DocumentMetadataRepository documentMetadataRepository;
    private final ElasticsearchIndexingService indexingService;
    private final CacheService cacheService;

    @Transactional
    public DocumentResponse indexDocument(String tenantId, DocumentRequest request) {
        var documentId = UUID.randomUUID().toString();
        var now = Instant.now();

        var metadata = DocumentMetadata.builder()
                .documentId(documentId)
                .tenantId(tenantId)
                .title(request.getTitle())
                .contentType(request.getContentType())
                .sizeBytes(request.getContent().getBytes(StandardCharsets.UTF_8).length)
                .createdAt(now)
                .updatedAt(now)
                .deleted(false)
                .build();

        documentMetadataRepository.save(metadata);
        indexingService.indexDocument(documentId, tenantId, request, now);

        log.info("Document created id={} tenant={}", documentId, tenantId);

        return DocumentResponse.builder()
                .id(documentId)
                .tenantId(tenantId)
                .title(request.getTitle())
                .content(request.getContent())
                .contentType(request.getContentType())
                .metadata(request.getMetadata())
                .createdAt(now)
                .updatedAt(now)
                .build();
    }

    public DocumentResponse getDocument(String tenantId, String documentId) {
        var cacheKey = cacheService.documentKey(tenantId, documentId);

        return cacheService.<DocumentResponse>get(cacheKey).orElseGet(() -> {
            var doc = documentSearchRepository
                    .findByIdAndTenantIdAndDeletedFalse(documentId, tenantId)
                    .orElseThrow(() -> new DocumentNotFoundException(documentId));

            var response = DocumentResponse.builder()
                    .id(doc.getId())
                    .tenantId(doc.getTenantId())
                    .title(doc.getTitle())
                    .content(doc.getContent())
                    .contentType(doc.getContentType())
                    .metadata(doc.getMetadata())
                    .createdAt(doc.getCreatedAt())
                    .updatedAt(doc.getUpdatedAt())
                    .build();

            cacheService.put(cacheKey, response);
            return response;
        });
    }

    @Transactional
    public void deleteDocument(String tenantId, String documentId) {
        var metadata = documentMetadataRepository
                .findByDocumentIdAndTenantIdAndDeletedFalse(documentId, tenantId)
                .orElseThrow(() -> new DocumentNotFoundException(documentId));

        metadata.setDeleted(true);
        metadata.setUpdatedAt(Instant.now());
        documentMetadataRepository.save(metadata);

        indexingService.softDeleteDocument(documentId, tenantId);
        cacheService.evict(cacheService.documentKey(tenantId, documentId));
        cacheService.evictByPattern(cacheService.tenantSearchPattern(tenantId));

        log.info("Document deleted id={} tenant={}", documentId, tenantId);
    }
}
