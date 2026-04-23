package com.docsearch.model.response;

import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.Builder;
import lombok.Data;

import java.time.Instant;
import java.util.List;

@Data
@Builder
@JsonInclude(JsonInclude.Include.NON_NULL)
public class SearchResult {

    private String query;
    private String tenantId;
    private long totalHits;
    private long searchTimeMs;
    private boolean cached;
    private int page;
    private int size;
    private List<SearchHit> hits;

    @Data
    @Builder
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public static class SearchHit {
        private String id;
        private String title;
        private String contentType;
        private float score;
        private String highlight;
        private Instant createdAt;
    }
}
