package io.opencelium.core.connector.store;

import io.opencelium.core.connector.store.ConnectorDocument.StoredSession;

/**
 * The connector session that a write of {@link ConnectorSessionService} stored, as the token that the end of that write
 * needs. The caller keeps it and gives it back; it has no content that a caller can read, and its text form shows none.
 */
public final class WrittenSession {

	private final StoredSession session;

	WrittenSession(StoredSession session) {
		this.session = session;
	}

	/** @return the stored connector session that the write kept */
	StoredSession session() {
		return session;
	}

	@Override
	public String toString() {
		return "WrittenSession[values=" + session.values().size() + "]";
	}

}
