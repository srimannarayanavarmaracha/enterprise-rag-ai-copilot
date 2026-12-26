package com.srimannarayana.rag.security;

import com.srimannarayana.rag.domain.RefreshTokenSession;
import com.srimannarayana.rag.domain.UserAccount;
import com.srimannarayana.rag.domain.UserRole;
import com.srimannarayana.rag.repository.RefreshTokenSessionRepository;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class RefreshTokenService {

    private static final int TOKEN_BYTES = 32;

    private final RefreshTokenSessionRepository repository;
    private final SecureRandom secureRandom;
    private final long expirationDays;

    public enum RotationStatus {
        SUCCESS,
        INVALID,
        REUSED
    }

    public record IssuedRefreshToken(
            String token,
            Instant expiresAt
    ) {}

    public record RotationResult(
            RotationStatus status,
            String email,
            String fullName,
            UserRole role,
            String refreshToken,
            Instant expiresAt
    ) {
        public static RotationResult invalid() {
            return new RotationResult(
                    RotationStatus.INVALID, null, null, null, null, null
            );
        }

        public static RotationResult reused() {
            return new RotationResult(
                    RotationStatus.REUSED, null, null, null, null, null
            );
        }
    }

    public RefreshTokenService(
            RefreshTokenSessionRepository repository,
            @Value("${security.refresh-token.expiration-days:7}")
            long expirationDays
    ) {
        if (expirationDays <= 0) {
            throw new IllegalArgumentException(
                    "Refresh-token expiration must be positive."
            );
        }

        this.repository = repository;
        this.expirationDays = expirationDays;
        this.secureRandom = new SecureRandom();
    }

    @Transactional
    public IssuedRefreshToken createSession(UserAccount user) {
        Instant now = Instant.now();
        Instant expiresAt = now.plus(expirationDays, ChronoUnit.DAYS);
        String rawToken = generateRawToken();

        RefreshTokenSession session = new RefreshTokenSession(
                hashToken(rawToken),
                UUID.randomUUID(),
                user,
                expiresAt
        );

        repository.save(session);

        return new IssuedRefreshToken(rawToken, expiresAt);
    }

    @Transactional
    public RotationResult rotate(String rawToken) {
        if (!isWellFormedToken(rawToken)) {
            return RotationResult.invalid();
        }

        Optional<RefreshTokenSession> optionalSession =
                repository.findByTokenHashForUpdate(hashToken(rawToken));

        if (optionalSession.isEmpty()) {
            return RotationResult.invalid();
        }

        RefreshTokenSession session = optionalSession.get();
        Instant now = Instant.now();

        if (session.getConsumedAt() != null
                || session.getRevokedAt() != null) {
            repository.revokeActiveFamily(session.getFamilyId(), now);
            return RotationResult.reused();
        }

        if (!session.getExpiresAt().isAfter(now)) {
            session.setRevokedAt(now);
            return RotationResult.invalid();
        }

        UserAccount user = session.getUserAccount();
        String replacementToken = generateRawToken();
        Instant replacementExpiry =
                now.plus(expirationDays, ChronoUnit.DAYS);

        session.setConsumedAt(now);

        RefreshTokenSession replacement = new RefreshTokenSession(
                hashToken(replacementToken),
                session.getFamilyId(),
                user,
                replacementExpiry
        );

        repository.save(replacement);

        return new RotationResult(
                RotationStatus.SUCCESS,
                user.getEmail(),
                user.getFullName(),
                user.getRole(),
                replacementToken,
                replacementExpiry
        );
    }

    @Transactional
    public void revokeFamilyForToken(String rawToken) {
        if (!isWellFormedToken(rawToken)) {
            return;
        }

        Optional<RefreshTokenSession> optionalSession =
                repository.findByTokenHashForUpdate(hashToken(rawToken));

        if (optionalSession.isEmpty()) {
            return;
        }

        repository.revokeActiveFamily(
                optionalSession.get().getFamilyId(),
                Instant.now()
        );
    }

    private boolean isWellFormedToken(String rawToken) {
        return rawToken != null
                && rawToken.matches("[A-Za-z0-9_-]{43}");
    }

    private String generateRawToken() {
        byte[] bytes = new byte[TOKEN_BYTES];
        secureRandom.nextBytes(bytes);

        return Base64.getUrlEncoder()
                .withoutPadding()
                .encodeToString(bytes);
    }

    private String hashToken(String rawToken) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(
                    rawToken.getBytes(StandardCharsets.UTF_8)
            );

            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(
                    "SHA-256 is unavailable.", ex
            );
        }
    }
}