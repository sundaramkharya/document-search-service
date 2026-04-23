package com.docsearch.model.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.Map;

@Data
public class DocumentRequest {

    @NotBlank(message = "Title is required")
    @Size(max = 500, message = "Title must not exceed 500 characters")
    private String title;

    @NotBlank(message = "Content is required")
    @Size(max = 1_000_000, message = "Content must not exceed 1MB")
    private String content;

    @Size(max = 100)
    private String contentType = "text/plain";

    private Map<String, String> metadata;
}
