package com.docsearch.service;

import com.docsearch.exception.DocumentNotFoundException;
import com.docsearch.model.document.DocumentIndex;
import com.docsearch.model.document.DocumentMetadata;
import com.docsearch.model.request.DocumentRequest;
import com.docsearch.model.response.DocumentResponse;
import com.docsearch.repository.DocumentMetadataRepository;
import com.docsearch.repository.DocumentSearchRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DocumentServiceTest {

    @Mock
    private DocumentSearchRepository documentSearchRepository;

    @Mock
    private DocumentMetadataRepository documentMetadataRepository;

    @Mock
    private ElasticsearchIndexingService indexingService;

    @Mock
    private CacheService cacheService;

    @InjectMocks
    private DocumentService documentService;

    private DocumentRequest sampleRequest;

    private static final String TENANT = "tenant-abc";
    private static final String DOC_ID = "doc-123";

    @BeforeEach
    void setUp() {
        sampleRequest = new DocumentRequest();
        sampleRequest.setTitle("Test Document");
        sampleRequest.setContent("Some content about distributed systems.");
        sampleRequest.setContentType("text/plain");
    }

    @Test
    void indexDocument_savesMetadataAndReturnsResponse() {
        when(documentMetadataRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        var response = documentService.indexDocument(TENANT, sampleRequest);

        assertThat(response).isNotNull();
        assertThat(response.getTenantId()).isEqualTo(TENANT);
        assertThat(response.getTitle()).isEqualTo("Test Document");
        assertThat(response.getId()).isNotNull();
        verify(documentMetadataRepository).save(any(DocumentMetadata.class));
    }

    @Test
    void getDocument_returnsCachedResult_onCacheHit() {
        var cached = DocumentResponse.builder().id(DOC_ID).tenantId(TENANT).title("Cached").build();
        when(cacheService.documentKey(TENANT, DOC_ID)).thenReturn("doc:tenant-abc:doc-123");
        when(cacheService.<DocumentResponse>get(anyString())).thenReturn(Optional.of(cached));

        var result = documentService.getDocument(TENANT, DOC_ID);

        assertThat(result.getTitle()).isEqualTo("Cached");
        verifyNoInteractions(documentSearchRepository);
    }

    @Test
    void getDocument_queriesElasticsearch_onCacheMiss() {
        var docIndex = DocumentIndex.builder()
                .id(DOC_ID)
                .tenantId(TENANT)
                .title("From ES")
                .content("Content")
                .createdAt(Instant.now())
                .updatedAt(Instant.now())
                .build();

        when(cacheService.documentKey(TENANT, DOC_ID)).thenReturn("doc:tenant-abc:doc-123");
        when(cacheService.<DocumentResponse>get(anyString())).thenReturn(Optional.empty());
        when(documentSearchRepository.findByIdAndTenantIdAndDeletedFalse(DOC_ID, TENANT))
                .thenReturn(Optional.of(docIndex));

        var result = documentService.getDocument(TENANT, DOC_ID);

        assertThat(result.getTitle()).isEqualTo("From ES");
        verify(cacheService).put(anyString(), any());
    }

    @Test
    void getDocument_throwsNotFound_whenDocumentMissing() {
        when(cacheService.documentKey(TENANT, DOC_ID)).thenReturn("doc:tenant-abc:doc-123");
        when(cacheService.<DocumentResponse>get(anyString())).thenReturn(Optional.empty());
        when(documentSearchRepository.findByIdAndTenantIdAndDeletedFalse(DOC_ID, TENANT))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> documentService.getDocument(TENANT, DOC_ID))
                .isInstanceOf(DocumentNotFoundException.class)
                .hasMessageContaining(DOC_ID);
    }

    @Test
    void deleteDocument_softDeletes_andEvictsCache() {
        var metadata = DocumentMetadata.builder()
                .documentId(DOC_ID)
                .tenantId(TENANT)
                .title("To Delete")
                .createdAt(Instant.now())
                .updatedAt(Instant.now())
                .deleted(false)
                .build();

        when(documentMetadataRepository.findByDocumentIdAndTenantIdAndDeletedFalse(DOC_ID, TENANT))
                .thenReturn(Optional.of(metadata));
        when(cacheService.documentKey(TENANT, DOC_ID)).thenReturn("doc:tenant-abc:doc-123");
        when(cacheService.tenantSearchPattern(TENANT)).thenReturn("search:tenant-abc:*");

        documentService.deleteDocument(TENANT, DOC_ID);

        assertThat(metadata.isDeleted()).isTrue();
        verify(documentMetadataRepository).save(metadata);
        verify(cacheService).evict(anyString());
        verify(cacheService).evictByPattern(anyString());
    }

    @Test
    void deleteDocument_throwsNotFound_whenNotOwned() {
        when(documentMetadataRepository.findByDocumentIdAndTenantIdAndDeletedFalse(DOC_ID, TENANT))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> documentService.deleteDocument(TENANT, DOC_ID))
                .isInstanceOf(DocumentNotFoundException.class);
    }
}
