package io.opencelium.core.connector.store;

import java.time.Instant;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.jspecify.annotations.Nullable;

import io.opencelium.core.connector.store.ConnectorDocument.StoredSession;
import io.opencelium.core.connector.store.ConnectorDocument.StoredValueId;

public final class KeptSession {

	static final KeptSession NONE = new KeptSession(0, Map.of(), Map.of(), items -> Map.of(), null);

	private final StoredSession withoutValues;

	private final Map<String, Instant> ends;

	private final Function<Set<String>, Map<String, String>> reader;

	private final @Nullable StoredSession stored;

	KeptSession(long invokerRevision, Map<String, String> valueIds, Map<String, Instant> ends,
			Function<Set<String>, Map<String, String>> reader, @Nullable StoredSession stored) {
		this.withoutValues = new StoredSession(invokerRevision, StoredValueId.listOf(valueIds), List.of());
		// Not Map.copyOf: it is very slow with many names of 1 hash code, which an OpenCelium user can choose.
		this.ends = Collections.unmodifiableMap(new HashMap<>(ends));
		this.reader = reader;
		this.stored = stored;
	}

	public Map<String, String> validValues(long invoker, Map<String, String> currentValueIds, Set<String> items,
			Instant now) {
		if (!withoutValues.isFor(invoker, currentValueIds)) {
			return Map.of();
		}
		// Not toUnmodifiableSet, for the same reason as in the constructor.
		Set<String> valid = items.stream().filter(item -> {
			Instant end = ends.get(item);
			return end != null && end.isAfter(now);
		}).collect(Collectors.toCollection(HashSet::new));
		return valid.isEmpty() ? Map.of() : reader.apply(Collections.unmodifiableSet(valid));
	}

	public Optional<WrittenSession> endToken() {
		return Optional.ofNullable(stored).map(WrittenSession::new);
	}

	@Override
	public String toString() {
		return "KeptSession[values=" + ends.size() + "]";
	}

}
