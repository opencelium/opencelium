package io.opencelium.core.connector.runs;

import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.springframework.modulith.NamedInterface;

import io.opencelium.common.invoker.Operation;
import io.opencelium.common.transport.ConnectorData;

/**
 * What a run of a workflow gets for 1 connector of its nodes: its data, or the reason why the run cannot use it. No
 * reason holds a value or the name of the connector, because each OpenCelium user who can read the run record sees the
 * reasons.
 */
@NamedInterface(name = "runs", propagate = false)
public sealed interface RunConnector {

	/**
	 * The owner of the workflow can use the connector, and each required item of its invoker has a value.
	 *
	 * @param data       the data of the connector for the engine, without a secret
	 * @param operations the pagination and the error conditions of each operation that a node with this connector names, by
	 *                   operation ID; no operation without one of these 2
	 */
	@NamedInterface(name = "runs", propagate = false)
	record Usable(ConnectorData data, Map<String, Operation> operations) implements RunConnector {

		/** The copy is a {@link HashMap}, because a person can choose many IDs with 1 hash code. */
		public Usable {
			operations = Collections.unmodifiableMap(new HashMap<>(operations));
		}

		/** Without the operations: a request can hold an address, and a log line can show the text of a record. */
		@Override
		public String toString() {
			return "Usable[data=" + data + ", operations=" + operations.size() + "]";
		}

	}

	/**
	 * The run has no reason against the connector, but the data of the connectors of the run is above its limit, so core
	 * does not keep the data of this one.
	 */
	@NamedInterface(name = "runs", propagate = false)
	record AboveLimit() implements RunConnector {

	}

	/**
	 * No connector of the current tenant has the connector key, or the owner of the workflow has no access level
	 * {@code execute} on it. The result does not tell the 2 cases apart, and it says nothing about the items.
	 */
	@NamedInterface(name = "runs", propagate = false)
	record NotUsable() implements RunConnector {

	}

	/**
	 * The owner of the workflow can use the connector, but a required item of its invoker has no value.
	 *
	 * @param missing the names of such items, in the order of the invoker. The list can have fewer names than the invoker
	 *                has such items, and it can be empty, because the caller limits the characters of the names.
	 */
	@NamedInterface(name = "runs", propagate = false)
	record ValuesMissing(List<String> missing) implements RunConnector {

		public ValuesMissing {
			missing = List.copyOf(missing);
		}

		/**
		 * Limits the names, because an invoker can have very many items.
		 *
		 * @param maxCharacters the most characters that the names can have together
		 * @return the same result with only the first names: the first name that does not fit ends the list, so a very
		 *         long name can give an empty list
		 */
		public ValuesMissing cutTo(int maxCharacters) {
			int names = 0;
			int free = maxCharacters;
			while (names < missing.size() && missing.get(names).length() <= free) {
				free -= missing.get(names).length();
				names++;
			}
			return new ValuesMissing(missing.subList(0, names));
		}

	}

}
