package com.docsearch.service;

import com.docsearch.model.document.DocumentIndex;
import com.docsearch.model.request.DocumentRequest;
import com.docsearch.repository.DocumentSearchRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

import java.time.Instant;

@Slf4j
@Service
@RequiredArgsConstructor
public class ElasticsearchIndexingService {

    private final DocumentSearchRepository documentSearchRepository;

    @Async("esIndexingExecutor")
    public void indexDocument(String documentId, String tenantId, DocumentRequest request, Instant createdAt) {
        try {
            var doc = DocumentIndex.builder()
                    .id(documentId)
                    .tenantId(tenantId)
                    .title(request.getTitle())
                    .content(request.getContent())
                    .contentType(request.getContentType())
                    .metadata(request.getMetadata())
                    .createdAt(createdAt)
                    .updatedAt(createdAt)
                    .deleted(false)
                    .build();

            documentSearchRepository.save(doc);
            log.info("ES index success id={} tenant={}", documentId, tenantId);
        } catch (Exception e) {
            log.error("ES index failed id={} tenant={} error={}", documentId, tenantId, e.getMessage());
        }
    }

    @Async("esIndexingExecutor")
    public void softDeleteDocument(String documentId, String tenantId) {
        try {
            documentSearchRepository.findByIdAndTenantIdAndDeletedFalse(documentId, tenantId)
                    .ifPresent(doc -> {
                        doc.setDeleted(true);
                        doc.setUpdatedAt(Instant.now());
                        documentSearchRepository.save(doc);
                        log.info("ES soft-delete success id={}", documentId);
                    });
        } catch (Exception e) {
            log.error("ES soft-delete failed id={} error={}", documentId, e.getMessage());
        }
    }
}
