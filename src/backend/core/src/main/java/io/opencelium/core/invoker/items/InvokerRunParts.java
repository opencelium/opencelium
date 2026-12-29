package io.opencelium.core.invoker.items;

import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.springframework.modulith.NamedInterface;

import io.opencelium.common.invoker.ConfigItem;
import io.opencelium.common.invoker.Operation;

/**
 * The parts of an invoker that a run needs for 1 of its connectors. The owner of the workflow can have no access level on
 * the invoker, so the value holds no default value of an item and no operation that the workflow does not name.
 */
@NamedInterface(name = "connectors", propagate = false)
public record InvokerRunParts(List<InvokerItem> items, List<ConfigItem> config, List<Operation> authentication,
		Map<String, Operation> operations) {

	/** The copy of the operations is a {@link HashMap}, because a person can choose many IDs with 1 hash code. */
	public InvokerRunParts {
		items = List.copyOf(items);
		config = List.copyOf(config);
		authentication = List.copyOf(authentication);
		operations = Collections.unmodifiableMap(new HashMap<>(operations));
	}

	/** Only the counts: a request can hold the address of an external system, and a log line can show a record. */
	@Override
	public String toString() {
		return "InvokerRunParts[items=" + items.size() + ", steps=" + authentication.size() + ", operations="
				+ operations.size() + "]";
	}

}
