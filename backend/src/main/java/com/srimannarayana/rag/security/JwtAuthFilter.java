package com.srimannarayana.rag.security;

import com.srimannarayana.rag.domain.UserAccount;
import com.srimannarayana.rag.repository.UserAccountRepository;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import java.io.IOException;
import java.util.List;

import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

@Component
public class JwtAuthFilter extends OncePerRequestFilter {

    private final JwtService jwtService;
    private final UserAccountRepository userAccountRepository;
    private final TokenRevocationService tokenRevocationService;

    public JwtAuthFilter(
            JwtService jwtService,
            UserAccountRepository userAccountRepository,
            TokenRevocationService tokenRevocationService
    ) {
        this.jwtService = jwtService;
        this.userAccountRepository = userAccountRepository;
        this.tokenRevocationService = tokenRevocationService;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {

        String header = request.getHeader("Authorization");

        if (header != null
                && header.startsWith("Bearer ")
                && SecurityContextHolder.getContext()
                        .getAuthentication() == null) {

            String token = header.substring(7);

            if (jwtService.isValid(token)) {
                String tokenId = jwtService.extractTokenId(token);

                boolean revoked;

                try {
                    revoked = tokenRevocationService.isRevoked(tokenId);
                } catch (TokenRevocationUnavailableException ex) {
                    response.setStatus(
                            HttpServletResponse.SC_SERVICE_UNAVAILABLE
                    );
                    response.setContentType(
                            MediaType.APPLICATION_PROBLEM_JSON_VALUE
                    );
                    response.getWriter().write(
                            "{\"title\":\"Authentication temporarily unavailable\","
                                    + "\"status\":503}"
                    );
                    return;
                }

                if (revoked) {
                    filterChain.doFilter(request, response);
                    return;
                }

                String email = jwtService.extractEmail(token);

                userAccountRepository.findByEmail(email)
                        .filter(user -> user.getRole() != null)
                        .ifPresent(this::authenticate);
            }
        }

        filterChain.doFilter(request, response);
    }

    private void authenticate(UserAccount user) {

        String authority = "ROLE_" + user.getRole().name();

        var authentication =
                new UsernamePasswordAuthenticationToken(
                        user.getEmail(),
                        null,
                        List.of(new SimpleGrantedAuthority(authority))
                );

        SecurityContextHolder.getContext()
                .setAuthentication(authentication);
    }
}