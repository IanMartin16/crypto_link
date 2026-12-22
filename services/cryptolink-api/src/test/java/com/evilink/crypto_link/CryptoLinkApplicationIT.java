package com.evilink.crypto_link;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.ScheduledAnnotationBeanPostProcessor;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import static org.junit.jupiter.api.Assertions.*;

@ActiveProfiles("integration")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK, properties = {
		"cryptolink.scheduling.enabled=false",
        "cryptolink.flyway.force=false",
        "cryptolink.stripe.mode=TEST",
        "cryptolink.stripe.secret-key=sk_test_context_only",
        "cryptolink.stripe.portal-url=https://example.invalid/",
        "cryptolink.resend.api-key=re_test_context_only",
        "cryptolink.resend.from=CryptoLink Integration <noreply@example.invalid>",
        "spring.flyway.enabled=true",
        "spring.flyway.clean-disabled=true",
        "spring.flyway.validate-on-migrate=true",
        "spring.jpa.hibernate.ddl-auto=none"
})
class CryptoLinkApplicationIT {

	private static final String DB_URL = "jdbc:postgresql://127.0.0.1:55432/cryptolink_test";

	private static final String DB_USER = "cryptolink_test";

	@Autowired
	private ApplicationContext context;

	@Autowired
	private JdbcTemplate jdbc;

	@Autowired
	private Flyway flyway;

	@DynamicPropertySource
	static void configureDatabase(
			DynamicPropertyRegistry registry) {

		String password = System.getenv("CRYPTOLINK_IT_DB_PASSWORD");

		if (password == null || password.isBlank()) {
			throw new IllegalStateException(
					"CRYPTOLINK_IT_DB_PASSWORD is required");
		}

		registry.add("spring.datasource.url", () -> DB_URL);
		registry.add("spring.datasource.username", () -> DB_USER);
		registry.add("spring.datasource.password", () -> password);

		registry.add("spring.flyway.url", () -> DB_URL);
		registry.add("spring.flyway.user", () -> DB_USER);
		registry.add("spring.flyway.password", () -> password);
	}

	@Test
	void contextLoadsWithIsolatedInfrastructure() {

		assertNotNull(context);

		assertEquals(
				"cryptolink_test",
				jdbc.queryForObject(
						"SELECT current_database()",
						String.class));

		assertEquals(
				DB_USER,
				jdbc.queryForObject(
						"SELECT current_user",
						String.class));

		assertTrue(
				context.getBeansOfType(
						ScheduledAnnotationBeanPostProcessor.class).isEmpty(),
				"Scheduled jobs must remain disabled");

		assertDoesNotThrow(flyway::validate);
	}
}