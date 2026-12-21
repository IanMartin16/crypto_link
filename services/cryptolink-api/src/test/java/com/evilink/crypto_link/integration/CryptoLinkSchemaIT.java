package com.evilink.crypto_link.integration;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;

import java.sql.DriverManager;

import static org.junit.jupiter.api.Assertions.*;

class CryptoLinkSchemaIT {

    private static final String URL =
        "jdbc:postgresql://127.0.0.1:55432/cryptolink_test";

    private static final String USER =
        "cryptolink_test";

    @Test
    void shouldReconstructDatabaseSchema() throws Exception {

        String password = System.getenv(
            "CRYPTOLINK_IT_DB_PASSWORD"
        );

        assertNotNull(
            password,
            "Integration database password is missing"
        );

        assertFalse(
            password.isBlank(),
            "Integration database password cannot be blank"
        );

        // 1. Verify target database before migration

        try (
            var connection = DriverManager.getConnection(
                URL, USER, password
            );

            var statement = connection.createStatement();

            var result = statement.executeQuery(
                "SELECT current_database(), current_user"
            )
        ) {

            assertTrue(result.next());

            assertEquals(
                "cryptolink_test",
                result.getString(1)
            );

            assertEquals(
                "cryptolink_test",
                result.getString(2)
            );
        }

        // 2. Configure Flyway independently of Spring Boot

        Flyway flyway = Flyway.configure()
            .dataSource(URL, USER, password)
            .locations("classpath:db/migration")
            .defaultSchema("public")
            .cleanDisabled(true)
            .load();

        // 3. Execute and validate migrations

        flyway.migrate();
        flyway.validate();

        var currentMigration = flyway.info().current();

        assertNotNull(currentMigration);

        assertEquals(
            "34",
            currentMigration.getVersion().getVersion()
        );

        // 4. Verify security and commercial tables

        try (
            var connection = DriverManager.getConnection(
                URL, USER, password
            );

            var statement = connection.createStatement();

            var result = statement.executeQuery("""
                SELECT
                    to_regclass(
                        'public.cryptolink_consumers'
                    ) IS NOT NULL,

                    to_regclass(
                        'public.cryptolink_api_keys'
                    ) IS NOT NULL,

                    to_regclass(
                        'public.cryptolink_fulfillments'
                    ) IS NOT NULL,

                    to_regclass(
                        'public.cryptolink_stripe_events'
                    ) IS NOT NULL
                """)
        ) {

            assertTrue(result.next());

            assertTrue(result.getBoolean(1));
            assertTrue(result.getBoolean(2));
            assertTrue(result.getBoolean(3));
            assertTrue(result.getBoolean(4));
        }
    }
}