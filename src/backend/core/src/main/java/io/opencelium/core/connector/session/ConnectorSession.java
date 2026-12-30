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

final class ConnectorSession implements KeptValues {

	private final ConnectorSessionService sessions;

	private final Clock clock;

	private final SendLocks locks;

	private final UserPrincipal sender;

	private final ConnectorForTest connector;

	private final long invokerRevision;

	private final Map<String, String> valueIds;

	/**
	 * {@code null} when the last call of {@link #use} gave no valid value and kept none: {@link #end} must not remove a
	 * connector session that this test did not use.
	 */
	private WrittenSession toEnd;

	ConnectorSession(ConnectorSessionService sessions, Clock clock, SendLocks locks, UserPrincipal sender,
			ConnectorForTest connector, long invokerRevision, Map<String, String> valueIds) {
		this.sessions = sessions;
		this.clock = clock;
		this.locks = locks;
		this.sender = sender;
		this.connector = connector;
		this.invokerRevision = invokerRevision;
		this.valueIds = valueIds;
	}

	@Override
	public <T> T use(Set<String> items, Send<T> send) {
		toEnd = null;
		return locks.hold(sender.tenantId(), connector.key(), Duration.ofSeconds(connector.timeoutSeconds()),
				() -> readSendAndKeep(items, send));
	}

	/**
	 * The read comes after the wait for the lock, and the write before its release: a test that waited must find the
	 * values that the test before it kept.
	 */
	private <T> T readSendAndKeep(Set<String> items, Send<T> send) {
		Optional<KeptSession> stored = sessions.readSession(sender, connector);
		Map<String, String> valid = stored
			.map(session -> session.validValues(invokerRevision, valueIds, items, clock.instant()))
			.orElse(Map.of());
		WrittenSession read = valid.isEmpty() ? null : stored.flatMap(KeptSession::endToken).orElse(null);
		Taken taken = new Taken();
		T result = send.send(valid, taken);
		WrittenSession leftStored = read;
		if (!taken.dropped && !taken.values.isEmpty()) {
			leftStored = sessions.keep(sender, connector, invokerRevision, valueIds, taken.values).orElse(read);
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

	@Override
	public String toString() {
		return "ConnectorSession[connector=" + connector.key() + ", invokerRevision=" + invokerRevision + "]";
	}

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

		@Override
		public String toString() {
			return "Taken[values=" + values.size() + ", dropped=" + dropped + "]";
		}

	}

}
