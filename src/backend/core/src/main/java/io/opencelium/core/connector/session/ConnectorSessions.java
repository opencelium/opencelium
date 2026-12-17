package io.opencelium.core.connector.session;

import java.time.Clock;

import org.springframework.stereotype.Service;

import io.opencelium.common.connector.KeptValues;
import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.connector.store.ConnectorForTest;
import io.opencelium.core.connector.store.ConnectorSessionService;

/**
 * The connector sessions: the kept values of the step items of a connector, as the contract of the module
 * {@code execution} sees them. A step item with a {@code lifetime} keeps the value that its authentication step gave
 * until the end of that lifetime, so a later request of the connector uses it and sends no step for it, whoever tests
 * the connector, as long as the OpenCelium user has the access level {@code execute}. A kept value is 1 secret of the
 * tenant, and the connector document names it; the connector storage writes it, and a change that removes the result
 * of the last test of the connector, and the delete of the connector, remove it.
 * <p>
 * The service gives the object of 1 connector for 1 test, which the run of the authentication steps calls on the thread
 * of the test, so that the call keeps the current tenant.
 */
@Service
public final class ConnectorSessions {

	private final ConnectorSessionService sessions;

	private final Clock clock;

	ConnectorSessions(ConnectorSessionService sessions, Clock clock) {
		this.sessions = sessions;
		this.clock = clock;
	}

	/**
	 * The kept values of a connector for a test of it.
	 *
	 * @param sender          the OpenCelium user who tests the connector
	 * @param connector       the connector as the test read it, with its connector session
	 * @param invokerRevision the revision number of the invoker at the start of the test; a connector session that has
	 *                        another revision number counts as none
	 * @return the kept values of the connector; the object is for this test, and it keeps nothing of it after the test
	 */
	public KeptValues forTest(UserPrincipal sender, ConnectorForTest connector, long invokerRevision) {
		return new ConnectorSession(sessions, clock, sender, connector, invokerRevision);
	}

}
