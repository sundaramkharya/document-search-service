package com.docsearch.model.document;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Entity
@Table(
        name = "document_metadata",
        indexes = {
                @Index(name = "idx_tenant_id", columnList = "tenantId"),
                @Index(name = "idx_tenant_doc", columnList = "tenantId, documentId")
        }
)
public class DocumentMetadata {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private String id;

    @Column(nullable = false, unique = true)
    private String documentId;

    @Column(nullable = false)
    private String tenantId;

    @Column(nullable = false, length = 500)
    private String title;

    @Column(length = 100)
    private String contentType;

    private long sizeBytes;

    @Column(nullable = false, updatable = false)
    private Instant createdAt;

    private Instant updatedAt;

    @Column(nullable = false)
    @Builder.Default
    private boolean deleted = false;
}
