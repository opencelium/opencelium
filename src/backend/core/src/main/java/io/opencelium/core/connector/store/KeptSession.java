package io.opencelium.core.connector.store;

import java.time.Instant;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * The connector session of a connector as a test reads it: the revision number of the invoker when core kept the
 * values, the end of the lifetime of each kept value, and a reader that decrypts the secrets of the values. The only way
 * to a kept value is {@link #validValues}, which decrypts a value only while it is valid. The session gives no secret ID,
 * and it shows no value in its text form.
 */
public final class KeptSession {

	/** A connector without a kept value. */
	static final KeptSession NONE = new KeptSession(0, Map.of(), items -> Map.of());

	private final long invokerRevision;

	private final Map<String, Instant> ends;

	private final Function<Set<String>, Map<String, String>> reader;

	/**
	 * @param invokerRevision the revision number of the invoker when core kept the values
	 * @param ends            the end of the lifetime of each kept value, by item name, also of a value that has ended
	 * @param reader          reads and decrypts the kept values of the items, by item name, at each call; it gives no
	 *                        value of an item that the session lacks
	 */
	KeptSession(long invokerRevision, Map<String, Instant> ends, Function<Set<String>, Map<String, String>> reader) {
		this.invokerRevision = invokerRevision;
		this.ends = Map.copyOf(ends);
		this.reader = reader;
	}

	/**
	 * The values that are valid now: the connector session counts only when the invoker still has the revision number
	 * that it had when core kept the values, and a value is valid until the end of its lifetime. The call decrypts the
	 * secrets of the valid values and no other secret.
	 *
	 * @param invoker the revision number of the invoker at the start of the test
	 * @param items   the names of the items whose values the caller can use
	 * @param now     the time now
	 * @return the text of each valid kept value among the items, by item name; empty when none is valid
	 */
	public Map<String, String> validValues(long invoker, Set<String> items, Instant now) {
		if (invoker != invokerRevision) {
			return Map.of();
		}
		Set<String> valid = Set.copyOf(items.stream().filter(item -> {
			Instant end = ends.get(item);
			return end != null && end.isAfter(now);
		}).toList());
		return valid.isEmpty() ? Map.of() : reader.apply(valid);
	}

	/** Only the number of values: a log line can show the text of an object. */
	@Override
	public String toString() {
		return "KeptSession[values=" + ends.size() + "]";
	}

}
