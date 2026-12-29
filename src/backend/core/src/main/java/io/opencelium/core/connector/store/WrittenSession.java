package io.opencelium.core.connector.store;

import io.opencelium.core.connector.store.ConnectorDocument.StoredSession;

public final class WrittenSession {

	private final StoredSession session;

	WrittenSession(StoredSession session) {
		this.session = session;
	}

	StoredSession session() {
		return session;
	}

	@Override
	public String toString() {
		return "WrittenSession[values=" + session.values().size() + "]";
	}

}
