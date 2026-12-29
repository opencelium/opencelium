package io.opencelium.core.invoker.items;

import java.util.List;

import org.springframework.modulith.NamedInterface;

import io.opencelium.common.invoker.ConfigItem;
import io.opencelium.common.invoker.Operation;

@NamedInterface(name = "connectors", propagate = false)
public record InvokerTestParts(List<InvokerItem> items, List<ConfigItem> config, List<Operation> authentication,
		Operation test, long revision) {

	public InvokerTestParts {
		items = List.copyOf(items);
		config = List.copyOf(config);
		authentication = List.copyOf(authentication);
	}

	/** Only the counts: a request can hold the address of an external system, and a log line can show this text. */
	@Override
	public String toString() {
		return "InvokerTestParts[items=" + items.size() + ", steps=" + authentication.size() + ", revision=" + revision
				+ "]";
	}

}
