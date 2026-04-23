package com.docsearch.model.response;

import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.Builder;
import lombok.Data;

import java.time.Instant;
import java.util.Map;

@Data
@Builder
@JsonInclude(JsonInclude.Include.NON_NULL)
public class DocumentResponse {

    private String id;
    private String tenantId;
    private String title;
    private String content;
    private String contentType;
    private Map<String, String> metadata;
    private Instant createdAt;
    private Instant updatedAt;
}
