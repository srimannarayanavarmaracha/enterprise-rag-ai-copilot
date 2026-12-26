package com.srimannarayana.rag.config;

import java.net.URI;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * Prevents a production deployment from accidentally accepting browser origins
 * intended only for local development. The production profile also forces
 * secure refresh cookies independently of environment-variable overrides.
 */
@Component
@Profile("production")
public class ProductionOriginGuard {

    public ProductionOriginGuard(
            @Value("${security.cookie.allowed-origins:}") String configuredOrigins) {
        List<String> origins = Arrays.stream(configuredOrigins.split(","))
                .map(String::trim)
                .filter(origin -> !origin.isEmpty())
                .toList();

        if (origins.isEmpty()) {
            throw new IllegalStateException(
                    "Production requires at least one explicit HTTPS browser origin.");
        }

        for (String origin : origins) {
            validateOrigin(origin);
        }
    }

    private static void validateOrigin(String value) {
        final URI uri;
        try {
            uri = URI.create(value);
        } catch (IllegalArgumentException exception) {
            throw invalidOrigin(value, exception);
        }

        String host = uri.getHost();
        String normalizedHost = host == null ? ""
                : host.replace("[", "").replace("]", "").toLowerCase(Locale.ROOT);
        boolean loopbackIpv4 = normalizedHost.matches("127(?:\\.\\d{1,3}){3}");
        boolean valid = "https".equalsIgnoreCase(uri.getScheme())
                && host != null
                && !host.isBlank()
                && !normalizedHost.equals("localhost")
                && !normalizedHost.endsWith(".localhost")
                && !loopbackIpv4
                && !normalizedHost.equals("::1")
                && (uri.getRawPath() == null || uri.getRawPath().isEmpty())
                && uri.getRawQuery() == null
                && uri.getRawFragment() == null
                && uri.getRawUserInfo() == null;

        if (!valid) {
            throw invalidOrigin(value, null);
        }
    }

    private static IllegalStateException invalidOrigin(String value, Exception cause) {
        return new IllegalStateException(
                "Invalid production browser origin. Configure HTTPS origins only; rejected: "
                        + safeOriginForMessage(value), cause);
    }

    private static String safeOriginForMessage(String value) {
        // Avoid reflecting credentials or arbitrary URI components into startup logs.
        try {
            URI uri = URI.create(value);
            String host = uri.getHost();
            return host == null ? "<invalid-origin>" : host.toLowerCase(Locale.ROOT);
        } catch (IllegalArgumentException ignored) {
            return "<invalid-origin>";
        }
    }
}
