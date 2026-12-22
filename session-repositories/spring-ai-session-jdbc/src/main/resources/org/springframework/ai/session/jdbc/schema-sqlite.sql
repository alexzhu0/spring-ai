-- SQLite has CREATE TABLE and CREATE INDEX IF NOT EXISTS, so the script is safe to
-- re-run (spring.ai.session.repository.jdbc.initialize-schema=always).
-- Foreign keys must be enabled per connection (e.g. foreign_keys=true on the jdbc:sqlite:
-- URL) so ON DELETE CASCADE removes index rows and events when a session is deleted.

CREATE TABLE IF NOT EXISTS AI_SESSION (
    id            TEXT    NOT NULL PRIMARY KEY,
    created_at    TEXT    NOT NULL,
    expires_at    TEXT,
    metadata      TEXT    NOT NULL,
    event_version INTEGER NOT NULL DEFAULT 0
);

CREATE INDEX IF NOT EXISTS idx_ai_session_expires_at
    ON AI_SESSION (expires_at);

-- Indexed metadata attributes: one row per session and indexed attribute name (by
-- default the principal name). findByIndex(name, value) is one query over this table.
CREATE TABLE IF NOT EXISTS AI_SESSION_INDEX (
    session_id    TEXT    NOT NULL,
    attr_name     TEXT    NOT NULL,
    attr_value    TEXT    NOT NULL,
    PRIMARY KEY (session_id, attr_name),
    CONSTRAINT fk_ai_session_index_session
        FOREIGN KEY (session_id) REFERENCES AI_SESSION (id) ON DELETE CASCADE
);

CREATE INDEX IF NOT EXISTS idx_ai_session_index_name_value
    ON AI_SESSION_INDEX (attr_name, attr_value);

CREATE TABLE IF NOT EXISTS AI_SESSION_EVENT (
    seq             INTEGER PRIMARY KEY AUTOINCREMENT,
    id              TEXT    NOT NULL UNIQUE,
    session_id      TEXT    NOT NULL,
    timestamp       TEXT    NOT NULL,
    -- Sized for EventType.MAX_NAME_LENGTH
    event_type      TEXT    NOT NULL DEFAULT 'MESSAGE',
    -- NULL for an event that is not a message
    message_type    TEXT,
    message_content TEXT,
    -- Message parts and metadata, or the payload of an event that is not a message
    payload         TEXT    NOT NULL,
    synthetic       INTEGER NOT NULL DEFAULT 0,
    metadata        TEXT    NOT NULL,
    CONSTRAINT fk_ai_session_event_session
        FOREIGN KEY (session_id) REFERENCES AI_SESSION (id) ON DELETE CASCADE
);

CREATE INDEX IF NOT EXISTS idx_ai_session_event_session_seq
    ON AI_SESSION_EVENT (session_id, seq);

-- The newest compaction boundary of a session, on every read of the active view
CREATE INDEX IF NOT EXISTS idx_ai_session_event_session_type_seq
    ON AI_SESSION_EVENT (session_id, event_type, seq);
