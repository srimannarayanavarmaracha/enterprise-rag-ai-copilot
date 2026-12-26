package com.srimannarayana.rag.config;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ProductionOriginGuardTest {

    @Test
    void acceptsExplicitHttpsOrigins() {
        assertDoesNotThrow(() -> new ProductionOriginGuard(
                "https://app.example.com,https://admin.example.com"));
    }

    @Test
    void rejectsMissingOrigins() {
        assertThrows(IllegalStateException.class,
                () -> new ProductionOriginGuard(" , "));
    }

    @Test
    void rejectsHttpAndLocalhostOrigins() {
        assertThrows(IllegalStateException.class,
                () -> new ProductionOriginGuard("http://app.example.com"));
        assertThrows(IllegalStateException.class,
                () -> new ProductionOriginGuard("https://localhost:3001"));
        assertThrows(IllegalStateException.class,
                () -> new ProductionOriginGuard("https://127.0.0.2"));
        assertThrows(IllegalStateException.class,
                () -> new ProductionOriginGuard("https://[::1]"));
        assertThrows(IllegalStateException.class,
                () -> new ProductionOriginGuard("https://app.example.com/path"));
    }
}
