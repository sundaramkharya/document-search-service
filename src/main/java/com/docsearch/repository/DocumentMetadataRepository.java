package com.docsearch.repository;

import com.docsearch.model.document.DocumentMetadata;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface DocumentMetadataRepository extends JpaRepository<DocumentMetadata, String> {

    Optional<DocumentMetadata> findByDocumentIdAndTenantIdAndDeletedFalse(String documentId, String tenantId);

    boolean existsByDocumentIdAndTenantId(String documentId, String tenantId);
}
