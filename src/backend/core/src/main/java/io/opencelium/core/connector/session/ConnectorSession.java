package io.opencelium.core.connector.session;

import java.time.Clock;
import java.time.Duration;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import io.opencelium.common.connector.KeptValues;
import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.connector.store.ConnectorForTest;
import io.opencelium.core.connector.store.ConnectorSessionService;
import io.opencelium.core.connector.store.KeptSession;
import io.opencelium.core.connector.store.KeptValue;
import io.opencelium.core.connector.store.WrittenSession;

/**
 * The kept values of 1 connector for 1 test. A call of {@link #use} waits for the lock of the tenant and the connector
 * key, and holds it for the send of the steps and the write of the kept values, so that in 1 core instance 1 send of the
 * steps at a time runs for 1 connector. The wait is at most the time limit of the connector. A call that does not get
 * the lock in that time runs without it, so that a send that hangs cannot block the next tests of the connector for
 * longer than 1 request; its send can then overlap with another send, and the conditional write of the connector
 * storage keeps the values of only 1 of 2 writes that race. Each call reads the stored connector session after the wait,
 * and gives the values that are valid at that time to the send: not the connector session that the test read at its
 * start, because a test that waited for the lock must find the values that the test before it kept. It keeps the values
 * that the send of the steps gives it, each with the end of its lifetime from the time of the call of
 * {@link KeptValues.Keep#value}: the time of the full response of the step. The values go to the connector storage after
 * the send, in 1 write, still inside the lock when the call holds it, so that the next send finds them, and so that a
 * failure of the write or a change of the connector during the test keeps no value and no secret of the test. A send
 * that throws an exception keeps nothing, and so does a send that drops its values, because a step could not go out.
 * <p>
 * The object remembers the connector session that its last call of {@link #use} left as the stored one: the one that it
 * wrote, or else the one whose valid values it gave to the send. {@link #end()} removes that connector session when the
 * request after the steps did not go out or failed with an exception, when a value made a step incorrect, or when a
 * request that used a kept value got the status code 401; the connector storage removes it only while it is still the
 * stored one. The lock spans the send of the steps, which waits for the responses of the external system, but not the
 * request after the steps: a test that waits for the lock waits at most the time limit of the connector.
 * <p>
 * The values of the connector session are the secrets of the tenant, and the object holds no copy: it reads them when the
 * send needs them, and the send gets them as texts for its requests. The object is for the thread of 1 test.
 */
final class ConnectorSession implements KeptValues {

	private final ConnectorSessionService sessions;

	private final Clock clock;

	private final SendLocks locks;

	private final UserPrincipal sender;

	private final ConnectorForTest connector;

	private final long invokerRevision;

	/**
	 * The connector session that the last call of {@link #use} left as the stored one; {@code null} when that call wrote
	 * none and gave no valid value.
	 */
	private WrittenSession toEnd;

	ConnectorSession(ConnectorSessionService sessions, Clock clock, SendLocks locks, UserPrincipal sender,
			ConnectorForTest connector, long invokerRevision) {
		this.sessions = sessions;
		this.clock = clock;
		this.locks = locks;
		this.sender = sender;
		this.connector = connector;
		this.invokerRevision = invokerRevision;
	}

	@Override
	public <T> T use(Set<String> items, Send<T> send) {
		toEnd = null;
		return locks.hold(sender.tenantId(), connector.key(), Duration.ofSeconds(connector.timeoutSeconds()),
				() -> readSendAndKeep(items, send));
	}

	/**
	 * Reads the stored connector session, sends the steps with its valid values and keeps the new values. The call runs
	 * inside the lock, or without it after the longest wait. A stored connector session that is gone, or that the sender
	 * or the revision number of the connector no longer allows, gives no valid value, and the send still runs.
	 */
	private <T> T readSendAndKeep(Set<String> items, Send<T> send) {
		Optional<KeptSession> stored = sessions.readSession(sender, connector);
		Map<String, String> valid = stored.map(session -> session.validValues(invokerRevision, items, clock.instant()))
			.orElse(Map.of());
		WrittenSession read = valid.isEmpty() ? null : stored.flatMap(KeptSession::endToken).orElse(null);
		Taken taken = new Taken();
		T result = send.send(valid, taken);
		WrittenSession leftStored = read;
		if (!taken.dropped && !taken.values.isEmpty()) {
			leftStored = sessions.keep(sender, connector, invokerRevision, taken.values).orElse(read);
		}
		toEnd = leftStored;
		return result;
	}

	@Override
	public void end() {
		WrittenSession ending = toEnd;
		toEnd = null;
		if (ending != null) {
			sessions.end(sender, connector.key(), ending);
		}
	}

	/** Only the connector key and the revision number of the invoker: the object stands for a connector with secrets. */
	@Override
	public String toString() {
		return "ConnectorSession[connector=" + connector.key() + ", invokerRevision=" + invokerRevision + "]";
	}

	/** The values that the send gave in 1 call of {@link #use}, with the end of the lifetime of each, until a drop. */
	private final class Taken implements Keep {

		private final Map<String, KeptValue> values = new LinkedHashMap<>();

		private boolean dropped;

		@Override
		public void value(String item, String value, int lifetimeSeconds) {
			if (!dropped) {
				values.put(item,
						new KeptValue(value, clock.instant().truncatedTo(ChronoUnit.MILLIS).plusSeconds(lifetimeSeconds)));
			}
		}

		@Override
		public void drop() {
			dropped = true;
			values.clear();
		}

		/** Only the number of values: a value can be a credential. */
		@Override
		public String toString() {
			return "Taken[values=" + values.size() + ", dropped=" + dropped + "]";
		}

	}

}
