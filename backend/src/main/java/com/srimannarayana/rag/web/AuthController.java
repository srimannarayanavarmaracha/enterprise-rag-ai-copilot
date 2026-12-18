package com.srimannarayana.rag.web;

import com.srimannarayana.rag.domain.UserAccount;
import com.srimannarayana.rag.repository.UserAccountRepository;
import com.srimannarayana.rag.security.JwtService;
import com.srimannarayana.rag.security.LoginAttemptService;
import com.srimannarayana.rag.security.LoginRateLimitException;
import com.srimannarayana.rag.security.TokenRevocationService;
import com.srimannarayana.rag.security.TokenRevocationUnavailableException;

import jakarta.servlet.http.HttpServletRequest;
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
            String token,
            String email,
            String fullName
    ) {}

    public AuthController(
            UserAccountRepository userRepository,
            PasswordEncoder passwordEncoder,
            JwtService jwtService,
            LoginAttemptService loginAttemptService,
            TokenRevocationService tokenRevocationService,
            @Value("${TRUSTED_PROXY_IP:}") String trustedProxyIp
    ) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.jwtService = jwtService;
        this.loginAttemptService = loginAttemptService;
        this.tokenRevocationService = tokenRevocationService;
        this.trustedProxyIp = trustedProxyIp == null
                ? ""
                : trustedProxyIp.trim();
    }

    @PostMapping("/register")
    @ResponseStatus(HttpStatus.CREATED)
    public AuthResponse register(
            @Valid @RequestBody RegisterRequest request
    ) {

        String email = normalizeEmail(request.email());
        String fullName = request.fullName().trim();

        if (fullName.isBlank()) {
            throw new IllegalArgumentException(
                    "Full name is required"
            );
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
            throw new IllegalArgumentException(
                    "Email already registered"
            );
        }

        UserAccount user = new UserAccount();

        user.setEmail(email);
        user.setFullName(fullName);
        user.setPasswordHash(
                passwordEncoder.encode(request.password())
        );

        UserAccount savedUser;

        try {
            // Flush immediately so concurrent duplicate registrations
            // are detected here rather than later at transaction commit.
            savedUser = userRepository.saveAndFlush(user);
        } catch (DataIntegrityViolationException ex) {

            // Translate a concurrent duplicate-email insertion into the
            // same response as the normal duplicate-email check.
            if (userRepository.existsByEmail(email)) {
                throw new IllegalArgumentException(
                        "Email already registered"
                );
            }

            // Preserve unrelated database integrity failures.
            throw ex;
        }

        String token = jwtService.generateToken(
                savedUser.getEmail(),
                savedUser.getRole()
        );

        return new AuthResponse(
                token,
                savedUser.getEmail(),
                savedUser.getFullName()
        );
    }

    @PostMapping("/login")
    public AuthResponse login(
            @Valid @RequestBody LoginRequest request,
            HttpServletRequest httpRequest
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
                        loginAttemptService.getRetryAfterSeconds(
                                clientIp
                        );

                throw new LoginRateLimitException(retryAfter);
            }

            throw new IllegalArgumentException(
                    "Invalid credentials"
            );
        }

        // Successful authentication resets the failed-attempt counter.
        loginAttemptService.clearAttempts(clientIp);

        String token = jwtService.generateToken(
                user.getEmail(),
                user.getRole()
        );

        return new AuthResponse(
                token,
                user.getEmail(),
                user.getFullName()
        );
    }

    @PostMapping("/logout")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void logout(
            @RequestHeader(
                    value = "Authorization",
                    required = false
            ) String authorization
    ) {
        if (authorization == null
                || !authorization.startsWith("Bearer ")) {
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "A valid bearer token is required."
            );
        }

        String token = authorization.substring(7);

        try {
            tokenRevocationService.revoke(
                    jwtService.extractTokenId(token),
                    jwtService.extractExpiration(token)
            );
        } catch (TokenRevocationUnavailableException ex) {
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "Token revocation is temporarily unavailable.",
                    ex
            );
        }
    }

    private String resolveClientIp(HttpServletRequest request) {

        String remoteIp = request.getRemoteAddr();

        // Trust X-Real-IP only when the immediate caller is our proxy.
        if (!trustedProxyIp.isBlank()
                && trustedProxyIp.equals(remoteIp)) {

            String realIp = request.getHeader("X-Real-IP");

            if (realIp != null && !realIp.isBlank()) {
                return realIp.trim();
            }
        }

        // Ignore forwarded headers from every other caller.
        return remoteIp;
    }

    private String normalizeEmail(String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }
}
