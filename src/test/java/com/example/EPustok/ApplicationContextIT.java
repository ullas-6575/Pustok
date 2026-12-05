package com.example.EPustok;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import com.example.EPustok.support.PostgresIT;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.jdbc.core.JdbcTemplate;

class ApplicationContextIT extends PostgresIT {

	@Autowired ApplicationContext context;
	@Autowired ConfigurableEnvironment environment;
	@Autowired JdbcTemplate jdbc;

	@Test
	void contextLoads() {
	}

	@Test
	void withoutTheDemoProfileNothingIsSeeded() {
		assertFalse(context.containsBean("demoDataSeeder"));
		assertEquals(0, jdbc.queryForObject(
				"SELECT COUNT(*) FROM identity_users WHERE email LIKE '%@demo.pustok.local'", Integer.class));
	}

	@Test
	void theTestProfileDoesNotImportTheLocalEnvFile() {
		// Only property source names are inspected; no value is read.
		assertFalse(environment.getPropertySources().stream().anyMatch(source -> source.getName().contains(".env")));
		// Only the import is left out: the rest of application.properties still applies.
		assertEquals("EPustok", environment.getProperty("spring.application.name"));
		assertEquals("never", environment.getProperty("spring.web.error.include-stacktrace"));
	}

}
