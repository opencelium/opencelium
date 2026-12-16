package io.opencelium.core.invoker.items;

import java.util.List;

import org.springframework.modulith.NamedInterface;

import io.opencelium.common.invoker.ConfigItem;
import io.opencelium.common.invoker.Operation;

/**
 * The parts of an invoker that a connector test needs, for a sender who can have no access level on the invoker: the
 * items of the config, the authentication steps, the test operation, and the revision number of the invoker. It holds
 * no other operation, no owner and no ACL entry, and no default value of an item.
 *
 * @param items          the items of the config in the order of the invoker, each without a default value
 * @param authentication the authentication steps in the order of the invoker; empty when the invoker has none
 * @param test           the test operation, with its request and its responses; {@code null} when the invoker has no
 *                       test operation
 * @param revision       the revision number of the invoker: each change of its content adds 1
 */
@NamedInterface(name = "connectors", propagate = false)
public record InvokerTestParts(List<InvokerItem> items, List<Operation> authentication, Operation test,
		long revision) {

	public InvokerTestParts {
		items = List.copyOf(items);
		authentication = List.copyOf(authentication);
	}

	/**
	 * @return the name and the access of each item in the form of the invoker format, in the order of the invoker, and
	 *         no other part of an item: no default value and no rule for a private item
	 */
	public List<ConfigItem> config() {
		return items.stream()
			.map(item -> new ConfigItem(item.name(), item.access().text(), null, null, null, null))
			.toList();
	}

	/** Only the counts: a request can hold the address of an external system, and a log line can show a record. */
	@Override
	public String toString() {
		return "InvokerTestParts[items=" + items.size() + ", steps=" + authentication.size() + ", revision=" + revision
				+ "]";
	}

}
