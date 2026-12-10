package com.srimannarayana.rag.security;

import com.srimannarayana.rag.domain.UserAccount;
import com.srimannarayana.rag.repository.UserAccountRepository;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import java.io.IOException;
import java.util.List;

import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

@Component
public class JwtAuthFilter extends OncePerRequestFilter {


    private final JwtService jwtService;
    private final UserAccountRepository userAccountRepository;

    public JwtAuthFilter(
            JwtService jwtService,
            UserAccountRepository userAccountRepository
    ) {
        this.jwtService = jwtService;
        this.userAccountRepository = userAccountRepository;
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

            boolean validToken = jwtService.isValid(token);


            if (validToken) {

                String email = jwtService.extractEmail(token);

                userAccountRepository.findByEmail(email)
                        .filter(user -> user.getRole() != null)
                        .ifPresent(user -> authenticate(user));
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