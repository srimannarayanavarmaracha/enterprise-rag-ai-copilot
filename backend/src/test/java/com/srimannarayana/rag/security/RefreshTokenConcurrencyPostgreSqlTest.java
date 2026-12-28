package com.srimannarayana.rag.security;

import com.srimannarayana.rag.domain.RefreshTokenSession;
import com.srimannarayana.rag.domain.UserAccount;
import com.srimannarayana.rag.repository.RefreshTokenSessionRepository;
import com.srimannarayana.rag.repository.UserAccountRepository;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.*;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties = {
        "spring.flyway.enabled=true",
        "spring.jpa.hibernate.ddl-auto=validate"
})
@ActiveProfiles({"test", "postgres-concurrency"})
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@Testcontainers
class RefreshTokenConcurrencyPostgreSqlTest {

    @Container
    private static final PostgreSQLContainer POSTGRES =
            new PostgreSQLContainer(
                    DockerImageName.parse("pgvector/pgvector:pg16")
            )
                    .withImagePullPolicy(image -> false)
                    .withInitScript("db/test-bootstrap.sql");

    @DynamicPropertySource
    static void configureDataSource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.datasource.driver-class-name",
                () -> "org.postgresql.Driver");

        // Use only the isolated Testcontainers database for Flyway.
        registry.add("spring.flyway.user", POSTGRES::getUsername);
        registry.add("spring.flyway.password", POSTGRES::getPassword);
    }

    @Autowired
    private RefreshTokenService service;

    @Autowired
    private RefreshTokenSessionRepository sessions;

    @Autowired
    private UserAccountRepository users;

    @Test
    void concurrentRotationDetectsReuseAndRevokesFamily() throws Exception {
        UserAccount user = new UserAccount();
        user.setEmail("concurrent-" + UUID.randomUUID() + "@example.com");
        user.setFullName("Concurrent Refresh Test");
        user.setPasswordHash("test-password-hash");
        user = users.saveAndFlush(user);

        var initial = service.createSession(user);
        String initialHash = hash(initial.token());

        RefreshTokenSession original = sessions.findAll().stream()
                .filter(s -> s.getTokenHash().equals(initialHash))
                .findFirst()
                .orElseThrow();

        UUID familyId = original.getFamilyId();

        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);

        Callable<RefreshTokenService.RotationResult> task = () -> {
            ready.countDown();
            if (!start.await(15, TimeUnit.SECONDS)) {
                throw new TimeoutException("Start signal timed out");
            }
            return service.rotate(initial.token());
        };

        try {
            var first = executor.submit(task);
            var second = executor.submit(task);

            assertTrue(ready.await(15, TimeUnit.SECONDS));
            start.countDown();

            var results = List.of(
                    first.get(30, TimeUnit.SECONDS),
                    second.get(30, TimeUnit.SECONDS)
            );

            assertEquals(1, results.stream()
                    .filter(r -> r.status()
                            == RefreshTokenService.RotationStatus.SUCCESS)
                    .count());

            assertEquals(1, results.stream()
                    .filter(r -> r.status()
                            == RefreshTokenService.RotationStatus.REUSED)
                    .count());

            var family = sessions.findAll().stream()
                    .filter(s -> s.getFamilyId().equals(familyId))
                    .toList();

            assertEquals(2, family.size());
            assertTrue(family.stream()
                    .allMatch(s -> s.getRevokedAt() != null));

            String replacement = results.stream()
                    .filter(r -> r.status()
                            == RefreshTokenService.RotationStatus.SUCCESS)
                    .findFirst()
                    .orElseThrow()
                    .refreshToken();

            assertNotNull(replacement);
            assertEquals(
                    RefreshTokenService.RotationStatus.REUSED,
                    service.rotate(replacement).status()
            );
        } finally {
            start.countDown();
            executor.shutdownNow();
            assertTrue(executor.awaitTermination(10, TimeUnit.SECONDS));
        }
    }

    private String hash(String token) throws Exception {
        return HexFormat.of().formatHex(
                MessageDigest.getInstance("SHA-256")
                        .digest(token.getBytes(StandardCharsets.UTF_8))
        );
    }
}