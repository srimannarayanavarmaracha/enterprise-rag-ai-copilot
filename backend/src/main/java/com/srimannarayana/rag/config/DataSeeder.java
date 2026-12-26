
package com.srimannarayana.rag.config;

import com.srimannarayana.rag.rag.DocumentIngestionService;
import com.srimannarayana.rag.repository.KnowledgeDocumentRepository;
import org.springframework.boot.CommandLineRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;


@Profile("!test & !production")
@Configuration
public class DataSeeder {

    @Bean
    CommandLineRunner seedRagData(
            KnowledgeDocumentRepository docRepository,
            DocumentIngestionService ingestionService
    ) {
        return args -> {

            if (docRepository.count() == 0) {
                ingestionService.ingestRawText(
                        "microservices-architecture-runbook.md",
                        """
                        Our production Java platform runs on Java 21 with Spring Boot and PostgreSQL pgvector.
                        For distributed transactions across order and inventory services, we use the Transactional Outbox
                        pattern paired with Apache Kafka and idempotency keys to guarantee at-least-once delivery without
                        duplicate charges. Rate limiting at the API gateway uses Redis Lua Token Bucket scripts with
                        an automatic in-memory fallback when Redis experiences transient network partitions.
                        """,
                        "system"
                );
            }
        };
    }
}
