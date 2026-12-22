/*
 * Copyright and licensing information for this source code can be found in
 * the NOTICE and LICENSE files distributed with this project.
 */

package org.springframework.ai.model.session.jdbc.autoconfigure;

import java.nio.file.Path;
import java.util.UUID;

import javax.sql.DataSource;

import org.assertj.core.api.InstanceOfAssertFactories;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.session.EventFilter;
import org.springframework.ai.session.Session;
import org.springframework.ai.session.SessionAttributes;
import org.springframework.ai.session.SessionEvent;
import org.springframework.ai.session.jdbc.JdbcSessionRepository;
import org.springframework.ai.session.jdbc.JdbcSessionRepositoryDialect;
import org.springframework.ai.session.jdbc.SqliteJdbcSessionRepositoryDialect;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration;
import org.springframework.boot.jdbc.autoconfigure.JdbcTemplateAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Tests for {@link JdbcSessionRepositoryAutoConfiguration} against a file-backed SQLite
 * database: the schema script found for the platform, run on startup, and the dialect
 * detected from the data source.
 *
 * @author Alexzhu
 */
class JdbcSessionRepositorySqliteAutoConfigurationTests {

	@TempDir
	static Path tempDir;

	private ApplicationContextRunner contextRunner() {
		// One database file for all tests, so every context after the first starts
		// against the existing schema. continue-on-error=false makes a failing statement
		// fail the startup instead of being hidden.
		return new ApplicationContextRunner()
			.withConfiguration(AutoConfigurations.of(JdbcSessionRepositoryAutoConfiguration.class,
					JdbcTemplateAutoConfiguration.class, DataSourceAutoConfiguration.class))
			.withPropertyValues(
					"spring.datasource.url=jdbc:sqlite:" + tempDir.resolve("session-autoconfig.db")
							+ "?foreign_keys=true",
					JdbcSessionRepositoryProperties.CONFIG_PREFIX + ".initialize-schema=always",
					JdbcSessionRepositoryProperties.CONFIG_PREFIX + ".continue-on-error=false");
	}

	@Test
	void schemaInitializerResolvesSqliteScript() {
		contextRunner().run(context -> assertThat(context.getBean(JdbcSessionRepositorySchemaInitializer.class))
			.extracting("settings.schemaLocations")
			.asInstanceOf(InstanceOfAssertFactories.LIST)
			.containsOnly("classpath:org/springframework/ai/session/jdbc/schema-sqlite.sql"));
	}

	@Test
	void databaseIsInitializedAndReRunnable() {
		contextRunner().run(context -> {
			assertThat(context).hasNotFailed();
			var initializer = context.getBean(JdbcSessionRepositorySchemaInitializer.class);
			assertThat(initializer.initializeDatabase()).isTrue();
		});
	}

	@Test
	void dialectIsDetected() {
		contextRunner().run(context -> assertThat(JdbcSessionRepositoryDialect.from(context.getBean(DataSource.class)))
			.isInstanceOf(SqliteJdbcSessionRepositoryDialect.class));
	}

	@Test
	void repositoryStoresSessionAndEvents() {
		contextRunner().run(context -> {
			JdbcSessionRepository repository = context.getBean(JdbcSessionRepository.class);
			String sessionId = UUID.randomUUID().toString();
			String principal = "user-sqlite-" + sessionId;
			repository
				.save(Session.builder().id(sessionId).metadata(SessionAttributes.PRINCIPAL_NAME, principal).build());
			repository
				.appendEvent(SessionEvent.builder().sessionId(sessionId).message(new UserMessage("Hello")).build());

			assertThat(repository.findByMetadata(SessionAttributes.PRINCIPAL_NAME, principal)).extracting(Session::id)
				.containsExactly(sessionId);
			assertThat(repository.findEvents(sessionId, EventFilter.all())).singleElement()
				.satisfies(event -> assertThat(event.getMessage().getText()).isEqualTo("Hello"));

			repository.delete(sessionId);

			assertThat(repository.findById(sessionId)).isNull();
			assertThat(repository.findEvents(sessionId, EventFilter.all())).isEmpty();
			assertThat(repository.findByMetadata(SessionAttributes.PRINCIPAL_NAME, principal)).isEmpty();
		});
	}

}
