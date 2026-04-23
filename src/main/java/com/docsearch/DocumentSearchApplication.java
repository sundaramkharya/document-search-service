package com.docsearch;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableAsync;

@SpringBootApplication
@EnableAsync
public class DocumentSearchApplication {

    public static void main(String[] args) {
        SpringApplication.run(DocumentSearchApplication.class, args);
    }
}
