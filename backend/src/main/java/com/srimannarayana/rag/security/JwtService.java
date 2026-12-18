package com.srimannarayana.rag.security;

import com.srimannarayana.rag.domain.UserRole;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.security.Keys;

import java.time.Instant;
import java.util.Date;
import java.util.UUID;

import javax.crypto.SecretKey;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Service
public class JwtService {

    private final SecretKey secretKey;
    private final long expirationSeconds;

    public JwtService(
            @Value("${security.jwt.secret}") String base64Secret,
            @Value("${security.jwt.expiration-seconds:86400}")
            long expirationSeconds
    ) {
        if (base64Secret == null || base64Secret.isBlank()) {
            throw new IllegalArgumentException(
                    "JWT secret must be configured"
            );
        }

        if (expirationSeconds <= 0) {
            throw new IllegalArgumentException(
                    "JWT expiration must be greater than zero"
            );
        }

        try {
            byte[] keyBytes = Decoders.BASE64.decode(base64Secret);
            this.secretKey = Keys.hmacShaKeyFor(keyBytes);
        } catch (RuntimeException exception) {
            throw new IllegalArgumentException(
                    "Invalid JWT secret. Configure a valid Base64-encoded "
                            + "secret with sufficient key length.",
                    exception
            );
        }

        this.expirationSeconds = expirationSeconds;
    }

    public String generateToken(String email, UserRole role) {

        if (email == null || email.isBlank()) {
            throw new IllegalArgumentException(
                    "Email is required to generate JWT"
            );
        }

        if (role == null) {
            throw new IllegalArgumentException(
                    "Role is required to generate JWT"
            );
        }

        Instant now = Instant.now();

        return Jwts.builder()
                .id(UUID.randomUUID().toString())
                .subject(email.trim())
                .claim("role", role.name())
                .issuedAt(Date.from(now))
                .expiration(
                        Date.from(now.plusSeconds(expirationSeconds))
                )
                .signWith(secretKey)
                .compact();
    }

    public String extractEmail(String token) {
        return parseClaims(token).getSubject();
    }

    public String extractTokenId(String token) {
        return parseClaims(token).getId();
    }

    public Instant extractExpiration(String token) {
        return parseClaims(token).getExpiration().toInstant();
    }

    public UserRole extractRole(String token) {

        String role = parseClaims(token).get("role", String.class);

        if (role == null || role.isBlank()) {
            throw new IllegalArgumentException(
                    "JWT role claim is missing"
            );
        }

        return UserRole.valueOf(role);
    }

    public boolean isValid(String token) {

        if (token == null || token.isBlank()) {
            return false;
        }

        try {
            Claims claims = parseClaims(token);

            String subject = claims.getSubject();
            String tokenId = claims.getId();
            Date expiration = claims.getExpiration();

            if (subject == null || subject.isBlank()
                    || tokenId == null || tokenId.isBlank()
                    || expiration == null
                    || !expiration.after(new Date())) {
                return false;
            }

            extractRole(token);

            return true;

        } catch (Exception exception) {
            return false;
        }
    }

    private Claims parseClaims(String token) {

        return Jwts.parser()
                .verifyWith(secretKey)
                .build()
                .parseSignedClaims(token)
                .getPayload();
    }
}