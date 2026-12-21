package com.evilink.crypto_link.integration;

import com.evilink.crypto_link.persistence.ApiKeyRepository;
import com.evilink.crypto_link.persistence.FulfillmentRepository;
import com.evilink.crypto_link.security.CredentialLifecycleService;

import org.flywaydb.core.Flyway;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;

import javax.sql.DataSource;

@Configuration(proxyBeanMethods = false)
@EnableTransactionManagement
public class IntegrationDatabaseConfig {

    @Bean
    public DataSource dataSource() throws Exception {

        String password = System.getenv(
            "CRYPTOLINK_IT_DB_PASSWORD"
        );

        if (password == null || password.isBlank()) {
            throw new IllegalStateException(
                "Integration database password is required"
            );
        }

        var ds = new DriverManagerDataSource();

        ds.setDriverClassName("org.postgresql.Driver");

        ds.setUrl(
            "jdbc:postgresql://127.0.0.1:55432/cryptolink_test"
        );

        ds.setUsername("cryptolink_test");
        ds.setPassword(password);

        // Verify the target database before any migration.

        try (
            var connection = ds.getConnection();
            var statement = connection.createStatement();
            var result = statement.executeQuery(
                "SELECT current_database(), current_user"
            )
        ) {
            if (!result.next()
                    || !"cryptolink_test".equals(result.getString(1))
                    || !"cryptolink_test".equals(result.getString(2))) {

                throw new IllegalStateException(
                    "Unexpected integration database"
                );
            }
        }

        Flyway flyway = Flyway.configure()
            .dataSource(ds)
            .locations("classpath:db/migration")
            .defaultSchema("public")
            .cleanDisabled(true)
            .load();

        flyway.migrate();
        flyway.validate();

        return ds;
    }

    @Bean
    public JdbcTemplate jdbcTemplate(DataSource ds) {
        return new JdbcTemplate(ds);
    }

    @Bean
    public PlatformTransactionManager transactionManager(
        DataSource ds
    ) {
        return new DataSourceTransactionManager(ds);
    }

    @Bean
    public ApiKeyRepository apiKeyRepository(
        JdbcTemplate jdbc
    ) {
        return new ApiKeyRepository(jdbc);
    }

    @Bean
    public FulfillmentRepository fulfillmentRepository(
        JdbcTemplate jdbc
    ) {
        return new FulfillmentRepository(jdbc);
    }

    @Bean
    public CredentialLifecycleService credentialLifecycleService(
        ApiKeyRepository repository
    ) {
        return new CredentialLifecycleService(repository);
    }
}