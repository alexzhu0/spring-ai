/*
 * Copyright and licensing information for this source code can be found in
 * the NOTICE and LICENSE files distributed with this project.
 */

package org.springframework.ai.chat.memory.repository.jdbc;

/**
 * Sqlite dialect for chat memory repository.
 *
 * @author guan xu
 * @author Yanming Zhou
 * @since 1.1.0
 * @deprecated since 2.1.0, for removal in 3.0.0, in favor of
 * {@code SqliteJdbcSessionRepositoryDialect} in {@code spring-ai-session-jdbc}
 */
@Deprecated(since = "2.1.0", forRemoval = true)
@SuppressWarnings("removal")
public class SqliteChatMemoryRepositoryDialect implements JdbcChatMemoryRepositoryDialect {

}
