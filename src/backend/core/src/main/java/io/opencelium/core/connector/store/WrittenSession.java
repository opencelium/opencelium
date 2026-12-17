package io.opencelium.core.connector.store;

import io.opencelium.core.connector.store.ConnectorDocument.StoredSession;

/**
 * A stored connector session as the token that its end needs: the connector session that a write of
 * {@link ConnectorSessionService} stored, or the one that {@link KeptSession#endToken()} shows. The caller keeps it and
 * gives it back; it has no content that a caller can read, and its text form shows none.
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
