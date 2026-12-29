package io.opencelium.core.connector.session;

import java.time.Clock;

import org.springframework.stereotype.Service;

import io.opencelium.common.connector.KeptValues;
import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.connector.store.ConnectorForTest;
import io.opencelium.core.connector.store.ConnectorSessionService;

@Service
public final class ConnectorSessions {

	private final ConnectorSessionService sessions;

	private final Clock clock;

	private final SendLocks locks = new SendLocks();

	ConnectorSessions(ConnectorSessionService sessions, Clock clock) {
		this.sessions = sessions;
		this.clock = clock;
	}

	public KeptValues forTest(UserPrincipal sender, ConnectorForTest connector, long invokerRevision) {
		return new ConnectorSession(sessions, clock, locks, sender, connector, invokerRevision);
	}

}
