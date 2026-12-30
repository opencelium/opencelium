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

import org.jspecify.annotations.Nullable;

import io.opencelium.core.connector.store.ConnectorDocument.StoredSession;

public final class KeptSession {

	static final KeptSession NONE = new KeptSession(0, Map.of(), items -> Map.of());

	private final long invokerRevision;

	private final Map<String, Instant> ends;

	private final Function<Set<String>, Map<String, String>> reader;

	private final StoredSession stored;

	KeptSession(long invokerRevision, Map<String, Instant> ends, Function<Set<String>, Map<String, String>> reader) {
		this(invokerRevision, ends, reader, null);
	}

	KeptSession(long invokerRevision, Map<String, Instant> ends, Function<Set<String>, Map<String, String>> reader,
			StoredSession stored) {
		this.invokerRevision = invokerRevision;
		// Not Map.copyOf: it is very slow with many names of 1 hash code, which an OpenCelium user can choose.
		this.ends = Collections.unmodifiableMap(new HashMap<>(ends));
		this.reader = reader;
		this.stored = stored;
	}

	KeptSession(long invokerRevision, Map<String, String> valueIds, Map<String, Instant> ends,
			Function<Set<String>, Map<String, String>> reader, @Nullable StoredSession stored) {
		throw new UnsupportedOperationException();
	}

	public Map<String, String> validValues(long invoker, Set<String> items, Instant now) {
		if (invoker != invokerRevision) {
			return Map.of();
		}
		// Not toUnmodifiableSet, for the same reason as in the constructor.
		Set<String> valid = items.stream().filter(item -> {
			Instant end = ends.get(item);
			return end != null && end.isAfter(now);
		}).collect(Collectors.toCollection(HashSet::new));
		return valid.isEmpty() ? Map.of() : reader.apply(Collections.unmodifiableSet(valid));
	}

	public Map<String, String> validValues(long invoker, Map<String, String> valueIds, Set<String> items,
			Instant now) {
		throw new UnsupportedOperationException();
	}

	public Optional<WrittenSession> endToken() {
		return Optional.ofNullable(stored).map(WrittenSession::new);
	}

	@Override
	public String toString() {
		return "KeptSession[values=" + ends.size() + "]";
	}

}
