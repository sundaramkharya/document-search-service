package com.docsearch.repository;

import com.docsearch.model.document.DocumentIndex;
import org.springframework.data.elasticsearch.repository.ElasticsearchRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface DocumentSearchRepository extends ElasticsearchRepository<DocumentIndex, String> {

    Optional<DocumentIndex> findByIdAndTenantIdAndDeletedFalse(String id, String tenantId);
}
