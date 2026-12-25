package io.opencelium.core.connector.store;

import java.time.Instant;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import io.opencelium.core.connector.store.ConnectorDocument.StoredSession;

/**
 * The connector session of a connector as a test reads it: the revision number of the invoker when core kept the
 * values, the end of the lifetime of each kept value, and a reader that decrypts the secrets of the values. The only way
 * to a kept value is {@link #validValues}, which decrypts a value only while it is valid. The only other thing that the
 * session gives is {@link #endToken}, which an end of the connector session needs and which holds no content that a
 * caller can read. The session gives no secret ID, and it shows no value in its text form.
 */
public final class KeptSession {

	/** A connector without a kept value. */
	static final KeptSession NONE = new KeptSession(0, Map.of(), items -> Map.of());

	private final long invokerRevision;

	private final Map<String, Instant> ends;

	private final Function<Set<String>, Map<String, String>> reader;

	/** The stored connector session that this object shows; {@code null} for a connector without one. */
	private final StoredSession stored;

	/**
	 * A connector session without a stored connector session behind it: {@link #endToken} gives nothing.
	 *
	 * @param invokerRevision the revision number of the invoker when core kept the values
	 * @param ends            the end of the lifetime of each kept value, by item name, also of a value that has ended
	 * @param reader          reads and decrypts the kept values of the items, by item name, at each call; it gives no
	 *                        value of an item that the session lacks
	 */
	KeptSession(long invokerRevision, Map<String, Instant> ends, Function<Set<String>, Map<String, String>> reader) {
		this(invokerRevision, ends, reader, null);
	}

	/**
	 * @param invokerRevision the revision number of the invoker when core kept the values
	 * @param ends            the end of the lifetime of each kept value, by item name, also of a value that has ended
	 * @param reader          reads and decrypts the kept values of the items, by item name, at each call; it gives no
	 *                        value of an item that the session lacks
	 * @param stored          the stored connector session that the object shows
	 */
	KeptSession(long invokerRevision, Map<String, Instant> ends, Function<Set<String>, Map<String, String>> reader,
			StoredSession stored) {
		this.invokerRevision = invokerRevision;
		// Not Map.copyOf: an OpenCelium user can choose many names with 1 hash code, and only a HashMap stays fast then.
		this.ends = Collections.unmodifiableMap(new HashMap<>(ends));
		this.reader = reader;
		this.stored = stored;
	}

	/**
	 * The values that are valid now: the connector session counts only when the invoker still has the revision number
	 * that it had when core kept the values, and a value is valid until the end of its lifetime. The call decrypts the
	 * secrets of the valid values and no other secret.
	 *
	 * @param invoker the revision number of the invoker at the start of the test
	 * @param items   the names of the items whose values the caller can use
	 * @param now     the time now
	 * @return the text of each valid kept value among the items, by item name; empty when none is valid, and when the
	 *         valid values have more characters together than the values of 1 run of the authentication steps can have
	 */
	public Map<String, String> validValues(long invoker, Set<String> items, Instant now) {
		if (invoker != invokerRevision) {
			return Map.of();
		}
		// A HashSet and no immutable set, for the same reason as the HashMap of the end times.
		Set<String> valid = items.stream().filter(item -> {
			Instant end = ends.get(item);
			return end != null && end.isAfter(now);
		}).collect(Collectors.toCollection(HashSet::new));
		return valid.isEmpty() ? Map.of() : reader.apply(Collections.unmodifiableSet(valid));
	}

	/**
	 * The token that {@link ConnectorSessionService#end} needs to remove this connector session as it is stored now,
	 * only while it is still the stored one. The token gives no secret ID and no value to its holder.
	 *
	 * @return the token; nothing for a connector without a stored connector session
	 */
	public Optional<WrittenSession> endToken() {
		return Optional.ofNullable(stored).map(WrittenSession::new);
	}

	/** Only the number of values: a log line can show the text of an object. */
	@Override
	public String toString() {
		return "KeptSession[values=" + ends.size() + "]";
	}

}
