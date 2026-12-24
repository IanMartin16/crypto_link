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

import com.evilink.crypto_link.security.ApiKeyFilter;
import com.evilink.crypto_link.security.ApiKeyStore;
import com.evilink.crypto_link.security.CredentialLifecycleService;

import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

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

	@Autowired
	private ApiKeyFilter apiKeyFilter;

	@Autowired
	private CredentialLifecycleService lifecycle;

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

	@Test
	@Transactional
	void shouldPreserveLegacyAuthenticationDuringTransition()
			throws Exception {

		// Defensa adicional antes de modificar datos de prueba
		assertEquals(
				"cryptolink_test",
				jdbc.queryForObject(
						"SELECT current_database()",
						String.class));

		MockMvc mvc = MockMvcBuilders
				.webAppContextSetup(
						(WebApplicationContext) context)
				.addFilters(apiKeyFilter)
				.build();

		record LegacyCase(
				String consumerType,
				String consumerStatus,
				ApiKeyStore.Plan plan) {
		}

		var cases = List.of(
				new LegacyCase(
						"INTERNAL",
						"ACTIVE",
						ApiKeyStore.Plan.PRO),
				new LegacyCase(
						"DEVELOPMENT",
						"ACTIVE",
						ApiKeyStore.Plan.PRO),
				new LegacyCase(
						"DEVELOPMENT",
						"ACTIVE",
						ApiKeyStore.Plan.BUSINESS),
				new LegacyCase(
						"EXTERNAL",
						"ACTIVE",
						ApiKeyStore.Plan.FREE),
				new LegacyCase(
						"UNCLASSIFIED",
						"PENDING_REVIEW",
						ApiKeyStore.Plan.BUSINESS));

		for (LegacyCase item : cases) {

			var issued = lifecycle.createExternal(
					item.plan(),
					null);

			// Reproducir el estado actual de nuestros consumidores
			int updated = jdbc.update("""
					UPDATE cryptolink_consumers
					SET consumer_type = ?,
					    status = ?
					WHERE id = ?
					""",
					item.consumerType(),
					item.consumerStatus(),
					issued.consumerId());

			assertEquals(1, updated);

			// Validar autenticación real a través del filtro
			mvc.perform(get("/v1/me")
					.header("x-api-key", issued.apiKey()))
					.andExpect(status().isOk())
					.andExpect(header().string(
							"X-Plan",
							item.plan().name()))
					.andExpect(jsonPath("$.plan")
							.value(item.plan().name()))
					.andExpect(
							jsonPath("$.limits.requestsPerMinute")
									.value(item.plan().requestsPerMinute))
					.andExpect(
							jsonPath("$.limits.maxSymbols")
									.value(item.plan().maxSymbols))
					.andExpect(
							jsonPath("$.limits.sseConnections")
									.value(item.plan().sseConnections));

			// Confirmar que la revocación del nuevo modelo
			// también bloquea la autenticación legacy.
			if ("EXTERNAL".equals(item.consumerType())) {

				assertTrue(lifecycle.revoke(
						issued.consumerId(),
						issued.credentialId()));

				mvc.perform(get("/v1/me")
						.header("x-api-key", issued.apiKey()))
						.andExpect(status().isUnauthorized());
			}

			if ("INTERNAL".equals(item.consumerType())) {

				assertEquals(
						1,
						jdbc.update("""
								UPDATE cryptolink_consumers
								SET status = 'SUSPENDED'
								WHERE id = ?
								""",
								issued.consumerId()));

				mvc.perform(get("/v1/me")
						.header("x-api-key", issued.apiKey()))
						.andExpect(status().isUnauthorized());
			}

			if ("UNCLASSIFIED".equals(item.consumerType())) {

				assertEquals(
						1,
						jdbc.update("""
								UPDATE cryptolink_consumers
								SET status = 'DISABLED'
								WHERE id = ?
								""",
								issued.consumerId()));

				mvc.perform(get("/v1/me")
						.header("x-api-key", issued.apiKey()))
						.andExpect(status().isUnauthorized());
			}
		}

		// Credencial inexistente
		mvc.perform(get("/v1/me")
				.header("x-api-key", "cl_invalid_test_key"))
				.andExpect(status().isUnauthorized());

		// Sin credencial
		mvc.perform(get("/v1/me"))
				.andExpect(status().isUnauthorized());
	}
}