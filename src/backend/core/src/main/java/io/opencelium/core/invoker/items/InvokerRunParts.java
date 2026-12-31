package io.opencelium.core.invoker.items;

import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.springframework.modulith.NamedInterface;

import io.opencelium.common.invoker.ConfigItem;
import io.opencelium.common.invoker.Operation;
import io.opencelium.common.invoker.RefusalRule;

@NamedInterface(name = "connectors", propagate = false)
public record InvokerRunParts(List<InvokerItem> items, List<ConfigItem> config, List<Operation> authentication,
		List<RefusalRule> refusalRules, Map<String, Operation> operations) {

	public InvokerRunParts {
		items = List.copyOf(items);
		config = List.copyOf(config);
		authentication = List.copyOf(authentication);
		refusalRules = List.copyOf(refusalRules);
		// Not Map.copyOf: an OpenCelium user can choose many IDs with 1 hash code, and only a HashMap stays fast then.
		operations = Collections.unmodifiableMap(new HashMap<>(operations));
	}

	/** Only the counts: a request can hold the address of an external system, and a log line can show this text. */
	@Override
	public String toString() {
		return "InvokerRunParts[items=" + items.size() + ", steps=" + authentication.size() + ", operations="
				+ operations.size() + "]";
	}

}
