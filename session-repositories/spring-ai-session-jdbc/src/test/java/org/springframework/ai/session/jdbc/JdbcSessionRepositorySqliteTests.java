/*
 * Copyright and licensing information for this source code can be found in
 * the NOTICE and LICENSE files distributed with this project.
 */

package org.springframework.ai.session.jdbc;

import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.sqlite.SQLiteConfig;
import org.sqlite.SQLiteDataSource;

import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.session.EventFilter;
import org.springframework.ai.session.Session;
import org.springframework.ai.session.SessionAttributes;
import org.springframework.ai.session.SessionEvent;
import org.springframework.ai.session.SessionRepository;
import org.springframework.ai.test.session.AbstractSessionRepositoryContractTests;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Tests for {@link JdbcSessionRepository} against a file-backed SQLite database, covering
 * the {@code ON CONFLICT} upsert and insert-if-absent statements, foreign-key cascade
 * deletes, schema script idempotency, and the shared dialect scenarios.
 *
 * @author Alexzhu
 */
class JdbcSessionRepositorySqliteTests {

	private static final String SCHEMA = "org/springframework/ai/session/jdbc/schema-sqlite.sql";

	@TempDir
	static Path tempDir;

	private static SQLiteDataSource dataSource;

	private JdbcSessionRepository repository;

	@BeforeAll
	static void initSchema() {
		SQLiteConfig config = new SQLiteConfig();
		config.enforceForeignKeys(true);
		config.setBusyTimeout(5000);
		config.setJournalMode(SQLiteConfig.JournalMode.WAL);

		dataSource = new SQLiteDataSource(config);
		dataSource.setUrl("jdbc:sqlite:" + tempDir.resolve("session-test.db"));

		ResourceDatabasePopulator populator = new ResourceDatabasePopulator(new ClassPathResource(SCHEMA));
		populator.execute(dataSource);
		// The script must be safe to re-run (initialize-schema=always).
		populator.execute(dataSource);
	}

	@BeforeEach
	void setUp() {
		new JdbcTemplate(dataSource).update("DELETE FROM AI_SESSION");
		this.repository = JdbcSessionRepository.builder().dataSource(dataSource).build();
	}

	@Test
	void dialectIsDetected() {
		assertThat(JdbcSessionRepositoryDialect.from(dataSource))
			.isInstanceOf(SqliteJdbcSessionRepositoryDialect.class);
	}

	@Test
	void saveUpdatesExistingSessionAndKeepsCreatedAt() {
		String sessionId = UUID.randomUUID().toString();
		Session created = this.repository
			.save(Session.builder().id(sessionId).metadata(SessionAttributes.PRINCIPAL_NAME, "user-a").build());

		Session updated = this.repository
			.save(Session.builder().id(sessionId).metadata(SessionAttributes.PRINCIPAL_NAME, "user-b").build());

		assertThat(updated.createdAt()).isEqualTo(created.createdAt());
		assertThat(updated.metadata()).containsEntry(SessionAttributes.PRINCIPAL_NAME, "user-b");
		assertThat(updated.expiresAt()).isNull();
	}

	@Test
	void deleteCascadesToEventsAndIndexRows() {
		String sessionId = UUID.randomUUID().toString();
		this.repository
			.save(Session.builder().id(sessionId).metadata(SessionAttributes.PRINCIPAL_NAME, "user-cascade").build());
		this.repository
			.appendEvent(SessionEvent.builder().sessionId(sessionId).message(new UserMessage("hello")).build());

		JdbcTemplate jdbcTemplate = new JdbcTemplate(dataSource);
		assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM AI_SESSION_INDEX WHERE session_id = ?",
				Integer.class, sessionId))
			.isEqualTo(1);
		assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM AI_SESSION_EVENT WHERE session_id = ?",
				Integer.class, sessionId))
			.isEqualTo(1);

		this.repository.delete(sessionId);

		assertThat(this.repository.findById(sessionId)).isNull();
		assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM AI_SESSION_INDEX WHERE session_id = ?",
				Integer.class, sessionId))
			.isZero();
		assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM AI_SESSION_EVENT WHERE session_id = ?",
				Integer.class, sessionId))
			.isZero();
	}

	@Test
	void idsThatDifferOnlyByTrailingSpacesAreDistinct() {
		this.repository.save(Session.builder().id("abc").metadata("owner", "first").build());
		assertThat(this.repository.saveIfAbsent(Session.builder().id("abc ").metadata("owner", "second").build()))
			.isTrue();

		assertThat(this.repository.findById("abc").metadata()).containsEntry("owner", "first");
		assertThat(this.repository.findById("abc ").metadata()).containsEntry("owner", "second");
		assertThat(new JdbcTemplate(dataSource).queryForObject("SELECT COUNT(*) FROM AI_SESSION", Integer.class))
			.isEqualTo(2);
	}

	@Test
	void lastWindowIsLimited() {
		String sessionId = UUID.randomUUID().toString();
		this.repository
			.save(Session.builder().id(sessionId).metadata(SessionAttributes.PRINCIPAL_NAME, "user-window").build());
		for (String text : List.of("one", "two", "three", "four")) {
			this.repository
				.appendEvent(SessionEvent.builder().sessionId(sessionId).message(new UserMessage(text)).build());
		}

		List<String> lastTwo = this.repository.findEvents(sessionId, EventFilter.lastN(2))
			.stream()
			.map(e -> e.getMessage().getText())
			.toList();

		assertThat(lastTwo).containsExactly("three", "four");
	}

	@Test
	void timestampsAreStoredAsUtcRegardlessOfJvmTimeZone() {
		DialectScenarios.timestampsAreStoredAsUtcRegardlessOfJvmTimeZone(this.repository, new JdbcTemplate(dataSource));
	}

	@Test
	void appendReplayInsideCallerTransactionKeepsItUsable() {
		DialectScenarios.appendReplayInsideCallerTransactionKeepsItUsable(this.repository,
				new JdbcTemplate(dataSource));
	}

	@Test
	void repeatedSummarizationOnlyAppendsAndProjectsView() {
		DialectScenarios.repeatedSummarizationOnlyAppendsAndProjectsView(this.repository);
	}

	/** The repository contract, run against SQLite. */
	@Nested
	class Contract extends AbstractSessionRepositoryContractTests {

		@Override
		protected SessionRepository createRepository() {
			return JdbcSessionRepository.builder().dataSource(dataSource).build();
		}

	}

}
