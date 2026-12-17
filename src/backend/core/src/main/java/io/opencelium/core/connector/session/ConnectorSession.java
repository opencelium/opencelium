package io.opencelium.core.connector.session;

import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

import io.opencelium.common.connector.KeptValues;
import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.connector.store.ConnectorForTest;
import io.opencelium.core.connector.store.ConnectorSessionService;
import io.opencelium.core.connector.store.KeptValue;
import io.opencelium.core.connector.store.WrittenSession;

/**
 * The kept values of 1 connector for 1 test. It gives the values that are valid at the start of the call, from the
 * connector session that the test read, and it keeps the values that the send of the steps gives it, each with the end
 * of its lifetime from the time of the call of {@link KeptValues.Keep#value}: the time of the full response of the
 * step. The values go to the connector storage after the send, in 1 write, so that a failure of the write or a change of
 * the connector during the test keeps no value and no secret of the test. A send that throws an exception keeps nothing,
 * and so does a send that drops its values, because its steps ended without an outcome of the request.
 * <p>
 * The object remembers the connector session that its last call of {@link #use} stored. {@link #end()} removes that
 * connector session when the request after the steps gave no outcome; the connector storage removes it only while it is
 * still the stored one. The object holds nothing during the request after the steps, so no lock of this part spans it.
 * <p>
 * The values of the connector session are the secrets of the tenant, and the object holds no copy: it reads them when the
 * send needs them, and the send gets them as texts for its requests. The object is for the thread of 1 test.
 */
final class ConnectorSession implements KeptValues {

	private final ConnectorSessionService sessions;

	private final Clock clock;

	private final UserPrincipal sender;

	private final ConnectorForTest connector;

	private final long invokerRevision;

	/** The connector session that the last call of {@link #use} stored; {@code null} when it stored none. */
	private WrittenSession written;

	ConnectorSession(ConnectorSessionService sessions, Clock clock, UserPrincipal sender, ConnectorForTest connector,
			long invokerRevision) {
		this.sessions = sessions;
		this.clock = clock;
		this.sender = sender;
		this.connector = connector;
		this.invokerRevision = invokerRevision;
	}

	@Override
	public <T> T use(Set<String> items, Send<T> send) {
		written = null;
		Map<String, String> valid = connector.session().validValues(invokerRevision, items, clock.instant());
		Taken taken = new Taken();
		T result = send.send(valid, taken);
		if (!taken.dropped && !taken.values.isEmpty()) {
			written = sessions.keep(sender, connector, invokerRevision, taken.values).orElse(null);
		}
		return result;
	}

	@Override
	public void end() {
		WrittenSession ending = written;
		written = null;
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
