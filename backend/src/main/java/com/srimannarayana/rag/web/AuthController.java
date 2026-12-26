package com.srimannarayana.rag.web;

import com.srimannarayana.rag.domain.UserAccount;
import com.srimannarayana.rag.repository.UserAccountRepository;
import com.srimannarayana.rag.security.AuthCookieService;
import com.srimannarayana.rag.security.JwtService;
import com.srimannarayana.rag.security.LoginAttemptService;
import com.srimannarayana.rag.security.LoginRateLimitException;
import com.srimannarayana.rag.security.RefreshTokenService;
import com.srimannarayana.rag.security.RefreshTokenService.IssuedRefreshToken;
import com.srimannarayana.rag.security.RefreshTokenService.RotationResult;
import com.srimannarayana.rag.security.RefreshTokenService.RotationStatus;
import com.srimannarayana.rag.security.TokenRevocationService;
import com.srimannarayana.rag.security.TokenRevocationUnavailableException;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.nio.charset.StandardCharsets;
import java.util.Locale;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {

    private static final long MAX_LOGIN_ATTEMPTS = 5;
    private static final int MAX_PASSWORD_BYTES = 72;

    private final UserAccountRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final LoginAttemptService loginAttemptService;
    private final TokenRevocationService tokenRevocationService;
    private final RefreshTokenService refreshTokenService;
    private final AuthCookieService authCookieService;
    private final String trustedProxyIp;

    public record RegisterRequest(
            @NotBlank @Email @Size(max = 150) String email,
            @NotBlank @Size(min = 12, max = 72) String password,
            @NotBlank @Size(max = 100) String fullName
    ) {}

    public record LoginRequest(
            @NotBlank @Email String email,
            @NotBlank String password
    ) {}

    public record AuthResponse(
            String accessToken,
            String email,
            String fullName
    ) {}

    public AuthController(
            UserAccountRepository userRepository,
            PasswordEncoder passwordEncoder,
            JwtService jwtService,
            LoginAttemptService loginAttemptService,
            TokenRevocationService tokenRevocationService,
            RefreshTokenService refreshTokenService,
            AuthCookieService authCookieService,
            @Value("${TRUSTED_PROXY_IP:}") String trustedProxyIp
    ) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.jwtService = jwtService;
        this.loginAttemptService = loginAttemptService;
        this.tokenRevocationService = tokenRevocationService;
        this.refreshTokenService = refreshTokenService;
        this.authCookieService = authCookieService;
        this.trustedProxyIp = trustedProxyIp == null
                ? ""
                : trustedProxyIp.trim();
    }

    @PostMapping("/register")
    @ResponseStatus(HttpStatus.CREATED)
    public AuthResponse register(
            @Valid @RequestBody RegisterRequest request,
            HttpServletResponse response
    ) {
        String email = normalizeEmail(request.email());
        String fullName = request.fullName().trim();

        if (fullName.isBlank()) {
            throw new IllegalArgumentException("Full name is required");
        }

        int passwordBytes = request.password()
                .getBytes(StandardCharsets.UTF_8)
                .length;

        if (passwordBytes > MAX_PASSWORD_BYTES) {
            throw new IllegalArgumentException(
                    "Password must not exceed 72 UTF-8 bytes"
            );
        }

        if (userRepository.existsByEmail(email)) {
            throw new IllegalArgumentException("Email already registered");
        }

        UserAccount user = new UserAccount();
        user.setEmail(email);
        user.setFullName(fullName);
        user.setPasswordHash(passwordEncoder.encode(request.password()));

        UserAccount savedUser;

        try {
            savedUser = userRepository.saveAndFlush(user);
        } catch (DataIntegrityViolationException ex) {
            if (userRepository.existsByEmail(email)) {
                throw new IllegalArgumentException("Email already registered");
            }
            throw ex;
        }

        return createAuthenticatedSession(savedUser, response);
    }

    @PostMapping("/login")
    public AuthResponse login(
            @Valid @RequestBody LoginRequest request,
            HttpServletRequest httpRequest,
            HttpServletResponse response
    ) {
        String clientIp = resolveClientIp(httpRequest);
        String email = normalizeEmail(request.email());

        UserAccount user = userRepository.findByEmail(email)
                .orElse(null);

        boolean passwordMatches = user != null
                && passwordEncoder.matches(
                        request.password(),
                        user.getPasswordHash()
                );

        if (!passwordMatches) {
            long attemptCount =
                    loginAttemptService.registerAttempt(clientIp);

            if (attemptCount > MAX_LOGIN_ATTEMPTS) {
                long retryAfter =
                        loginAttemptService.getRetryAfterSeconds(clientIp);

                throw new LoginRateLimitException(retryAfter);
            }

            throw new IllegalArgumentException("Invalid credentials");
        }

        loginAttemptService.clearAttempts(clientIp);

        return createAuthenticatedSession(user, response);
    }

    @PostMapping("/refresh")
    public AuthResponse refresh(
            @CookieValue(
                    value = AuthCookieService.REFRESH_COOKIE_NAME,
                    required = false
            ) String refreshToken,
            HttpServletRequest request,
            HttpServletResponse response
    ) {
        authCookieService.validateRefreshRequest(request);

        if (refreshToken == null || refreshToken.isBlank()) {
            authCookieService.clearRefreshCookie(response);
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "Refresh session is missing or expired."
            );
        }

        RotationResult result = refreshTokenService.rotate(refreshToken);

        if (result.status() != RotationStatus.SUCCESS) {
            authCookieService.clearRefreshCookie(response);
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    result.status() == RotationStatus.REUSED
                            ? "Refresh-token reuse detected. Please sign in again."
                            : "Refresh session is invalid or expired."
            );
        }

        authCookieService.addRefreshCookie(
                response,
                result.refreshToken()
        );

        String accessToken = jwtService.generateToken(
                result.email(),
                result.role()
        );

        return new AuthResponse(
                accessToken,
                result.email(),
                result.fullName()
        );
    }

    @PostMapping("/logout")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void logout(
            @CookieValue(
                    value = AuthCookieService.REFRESH_COOKIE_NAME,
                    required = false
            ) String refreshToken,
            @RequestHeader(
                    value = "Authorization",
                    required = false
            ) String authorization,
            HttpServletRequest request,
            HttpServletResponse response
    ) {
        authCookieService.validateRefreshRequest(request);

        // Clear the browser cookie even if server-side revocation fails.
        authCookieService.clearRefreshCookie(response);

        if (refreshToken != null && !refreshToken.isBlank()) {
            refreshTokenService.revokeFamilyForToken(refreshToken);
        }

        if (authorization == null
                || !authorization.startsWith("Bearer ")) {
            return;
        }

        String token = authorization.substring(7);

        // An expired access token is already unusable. The refresh family
        // has still been revoked above, so logout can complete safely.
        if (!jwtService.isValid(token)) {
            return;
        }

        try {
            tokenRevocationService.revoke(
                    jwtService.extractTokenId(token),
                    jwtService.extractExpiration(token)
            );
        } catch (TokenRevocationUnavailableException ex) {
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "Access-token revocation is temporarily unavailable.",
                    ex
            );
        }
    }

    private AuthResponse createAuthenticatedSession(
            UserAccount user,
            HttpServletResponse response
    ) {
        IssuedRefreshToken refreshToken =
                refreshTokenService.createSession(user);

        authCookieService.addRefreshCookie(
                response,
                refreshToken.token()
        );

        String accessToken = jwtService.generateToken(
                user.getEmail(),
                user.getRole()
        );

        return new AuthResponse(
                accessToken,
                user.getEmail(),
                user.getFullName()
        );
    }

    private String resolveClientIp(HttpServletRequest request) {
        String remoteIp = request.getRemoteAddr();

        if (!trustedProxyIp.isBlank()
                && trustedProxyIp.equals(remoteIp)) {
            String realIp = request.getHeader("X-Real-IP");

            if (realIp != null && !realIp.isBlank()) {
                return realIp.trim();
            }
        }

        return remoteIp;
    }

    private String normalizeEmail(String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }
}