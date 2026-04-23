package com.docsearch.service;

import co.elastic.clients.elasticsearch._types.query_dsl.Query;
import com.docsearch.model.document.DocumentIndex;
import com.docsearch.model.response.SearchResult;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.elasticsearch.client.elc.NativeQuery;
import org.springframework.data.elasticsearch.core.ElasticsearchOperations;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class SearchService {

    private final ElasticsearchOperations elasticsearchOperations;
    private final CacheService cacheService;

    public SearchResult search(String tenantId, String queryStr, int page, int size) {
        var cacheKey = cacheService.searchKey(tenantId, queryStr, page, size);

        var cached = cacheService.<SearchResult>get(cacheKey).orElse(null);
        if (cached != null) {
            cached.setCached(true);
            return cached;
        }

        long start = System.currentTimeMillis();

        var esQuery = Query.of(q -> q
                .bool(b -> b
                        .must(m -> m.multiMatch(mm -> mm
                                .fields(List.of("title^2", "content"))
                                .query(queryStr)
                                .fuzziness("AUTO")))
                        .filter(f -> f.term(t -> t.field("tenantId").value(tenantId)))
                        .filter(f -> f.term(t -> t.field("deleted").value(false)))
                )
        );

        var nativeQuery = NativeQuery.builder()
                .withQuery(esQuery)
                .withPageable(PageRequest.of(page, size))
                .build();

        var searchHits = elasticsearchOperations.search(nativeQuery, DocumentIndex.class);
        long elapsed = System.currentTimeMillis() - start;

        var hits = searchHits.getSearchHits().stream()
                .map(hit -> {
                    var doc = hit.getContent();
                    String highlight = null;
                    var hlField = hit.getHighlightFields().get("content");
                    if (hlField != null && !hlField.isEmpty()) {
                        highlight = hlField.get(0);
                    }
                    return SearchResult.SearchHit.builder()
                            .id(hit.getId())
                            .title(doc.getTitle())
                            .contentType(doc.getContentType())
                            .score(hit.getScore())
                            .highlight(highlight)
                            .createdAt(doc.getCreatedAt())
                            .build();
                })
                .collect(Collectors.toList());

        var result = SearchResult.builder()
                .query(queryStr)
                .tenantId(tenantId)
                .totalHits(searchHits.getTotalHits())
                .searchTimeMs(elapsed)
                .cached(false)
                .page(page)
                .size(size)
                .hits(hits)
                .build();

        cacheService.put(cacheKey, result);

        log.info("Search tenant={} query=\"{}\" hits={} ms={}",
                tenantId, queryStr, searchHits.getTotalHits(), elapsed);

        return result;
    }
}
