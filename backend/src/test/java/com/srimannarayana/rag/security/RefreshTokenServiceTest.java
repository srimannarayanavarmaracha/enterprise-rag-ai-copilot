package com.srimannarayana.rag.security;

import static org.junit.jupiter.api.Assertions.*;

import com.srimannarayana.rag.domain.RefreshTokenSession;
import com.srimannarayana.rag.domain.UserAccount;
import com.srimannarayana.rag.repository.RefreshTokenSessionRepository;
import com.srimannarayana.rag.repository.UserAccountRepository;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

@SpringBootTest
@ActiveProfiles("test")
class RefreshTokenServiceTest {

    @Autowired
    private RefreshTokenService refreshTokenService;

    @Autowired
    private RefreshTokenSessionRepository refreshTokenSessionRepository;

    @Autowired
    private UserAccountRepository userAccountRepository;

    @Test
    void shouldStoreOnlyHashedRefreshToken() throws Exception {
        UserAccount user = createUser();
        RefreshTokenService.IssuedRefreshToken issued =
                refreshTokenService.createSession(user);

        String expectedHash = hash(issued.token());

        RefreshTokenSession session = refreshTokenSessionRepository
                .findAll()
                .stream()
                .filter(item -> item.getTokenHash().equals(expectedHash))
                .findFirst()
                .orElseThrow();

        assertEquals(64, session.getTokenHash().length());
        assertNotEquals(issued.token(), session.getTokenHash());
        assertTrue(session.getExpiresAt().isAfter(session.getCreatedAt()));
    }

    @Test
    void shouldRotateTokenAndRevokeFamilyWhenOldTokenIsReused()
            throws Exception {
        UserAccount user = createUser();
        RefreshTokenService.IssuedRefreshToken initial =
                refreshTokenService.createSession(user);

        RefreshTokenService.RotationResult firstRotation =
                refreshTokenService.rotate(initial.token());

        assertEquals(
                RefreshTokenService.RotationStatus.SUCCESS,
                firstRotation.status()
        );
        assertNotNull(firstRotation.refreshToken());
        assertNotEquals(initial.token(), firstRotation.refreshToken());

        RefreshTokenService.RotationResult replay =
                refreshTokenService.rotate(initial.token());

        assertEquals(
                RefreshTokenService.RotationStatus.REUSED,
                replay.status()
        );

        String initialHash = hash(initial.token());
        RefreshTokenSession originalSession = refreshTokenSessionRepository
                .findAll()
                .stream()
                .filter(item -> item.getTokenHash().equals(initialHash))
                .findFirst()
                .orElseThrow();

        var familySessions = refreshTokenSessionRepository.findAll()
                .stream()
                .filter(item -> item.getFamilyId().equals(
                        originalSession.getFamilyId()
                ))
                .toList();

        assertEquals(2, familySessions.size());
        assertTrue(familySessions.stream()
                .allMatch(item -> item.getRevokedAt() != null));
    }

    @Test
    void shouldRejectMalformedRefreshToken() {
        RefreshTokenService.RotationResult result =
                refreshTokenService.rotate("not-a-valid-refresh-token");

        assertEquals(
                RefreshTokenService.RotationStatus.INVALID,
                result.status()
        );
    }

    @Test
    void shouldRejectWellFormedButUnknownRefreshToken() {
        String unknownToken = "B".repeat(43);

        RefreshTokenService.RotationResult result =
                refreshTokenService.rotate(unknownToken);

        assertEquals(
                RefreshTokenService.RotationStatus.INVALID,
                result.status()
        );
        assertNull(result.refreshToken());
    }

    @Test
    void shouldRejectExpiredRefreshToken() throws Exception {
        UserAccount user = createUser();

        String rawToken = "A".repeat(43);
        String tokenHash = hash(rawToken);

        RefreshTokenSession expired = new RefreshTokenSession(
                tokenHash,
                UUID.randomUUID(),
                user,
                java.time.Instant.now().minusSeconds(60)
        );

        refreshTokenSessionRepository.saveAndFlush(expired);

        RefreshTokenService.RotationResult result =
                refreshTokenService.rotate(rawToken);

        assertEquals(
                RefreshTokenService.RotationStatus.INVALID,
                result.status()
        );
        assertNull(result.refreshToken());

        RefreshTokenSession stored =
                refreshTokenSessionRepository.findById(expired.getId())
                        .orElseThrow();

        assertNotNull(stored.getRevokedAt());
        assertNull(stored.getConsumedAt());
    }
    private UserAccount createUser() {
        UserAccount user = new UserAccount();
        user.setEmail("refresh-test-" + UUID.randomUUID() + "@example.com");
        user.setFullName("Refresh Token Test");
        user.setPasswordHash("test-password-hash");

        return userAccountRepository.saveAndFlush(user);
    }

    private String hash(String token) throws Exception {
        byte[] digest = MessageDigest.getInstance("SHA-256")
                .digest(token.getBytes(StandardCharsets.UTF_8));

        return HexFormat.of().formatHex(digest);
    }
}