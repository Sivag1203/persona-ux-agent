package com.uxagent;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;

import com.uxagent.catalog.CatalogService;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
@ActiveProfiles("test")
class BackendApplicationTests {

	@Autowired
	CatalogService catalog;

	@Autowired
	JdbcClient jdbc;

	@Test
	void contextLoadsMigratesAndLoadsTheShippedCatalog() {
		assertThat(catalog.personas()).hasSizeGreaterThanOrEqualTo(4);
		assertThat(catalog.journeys()).extracting(j -> j.key()).contains("purchase", "register", "support");
		assertThat(jdbc.sql("select count(*) from persona").query(Integer.class).single()).isGreaterThanOrEqualTo(4);
		assertThat(jdbc.sql("select count(*) from flyway_schema_history where success").query(Integer.class).single()).isGreaterThanOrEqualTo(1);
	}

}
