/*
 * Copyright and licensing information for this source code can be found in
 * the NOTICE and LICENSE files distributed with this project.
 */

package org.springframework.ai.session.jdbc;

/**
 * The dialect of SQLite.
 * <p>
 * The upsert uses {@code INSERT ... ON CONFLICT (id) DO UPDATE} so that an update
 * refreshes only {@code expires_at} and {@code metadata}, leaving {@code created_at} and
 * {@code event_version} untouched. The insert-if-absent uses
 * {@code INSERT ... ON CONFLICT (id) DO NOTHING} and reports an existing id through the
 * update count, because Spring's {@code sql-error-codes.xml} has no SQLite entry and a
 * plain {@code INSERT} would fail with an uncategorized SQL exception rather than
 * {@code DuplicateKeyException}. The default {@code LIMIT ?} serves as the row limit.
 * <p>
 * SQLite disables foreign-key enforcement by default on every connection. Connections
 * must enable {@code PRAGMA foreign_keys = ON} (for example, {@code foreign_keys=true} on
 * the {@code jdbc:sqlite:} URL or {@code SQLiteConfig.enforceForeignKeys(true)}) so that
 * {@code ON DELETE CASCADE} removes event and index rows when a session is deleted.
 * <p>
 * SQLite's built-in {@code LOWER()} function folds ASCII characters only;
 * case-insensitive keyword search for non-ASCII characters requires the SQLite ICU
 * extension.
 *
 * @author Alexzhu
 * @since 2.1.2
 */
public class SqliteJdbcSessionRepositoryDialect implements JdbcSessionRepositoryDialect {

	@Override
	public String getUpsertSessionSql() {
		return """
				INSERT INTO AI_SESSION (id, created_at, expires_at, metadata)
				VALUES (?, ?, ?, ?)
				ON CONFLICT (id) DO UPDATE
					SET expires_at = excluded.expires_at,
						metadata = excluded.metadata
				""";
	}

	@Override
	public String getInsertSessionIfAbsentSql() {
		// Spring's sql-error-codes.xml has no SQLite entry, so a plain INSERT would
		// throw UncategorizedSQLException rather than DuplicateKeyException; ignore the
		// conflict instead and report it through the update count.
		return """
				INSERT INTO AI_SESSION (id, created_at, expires_at, metadata)
				VALUES (?, ?, ?, ?)
				ON CONFLICT (id) DO NOTHING
				""";
	}

}
