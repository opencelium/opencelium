package io.opencelium.core.invoker.items;

import java.util.List;

import org.springframework.modulith.NamedInterface;

import io.opencelium.common.invoker.ConfigItem;

/**
 * The parts of an invoker that the make and the change of the values of a connector need: the items of the config, and
 * the URL of each request of the invoker, which give the accepted addresses of the connector. An OpenCelium user with
 * the access level {@code view} on the invoker can read each of these parts in the invoker itself.
 */
@NamedInterface(name = "connectors", propagate = false)
public record InvokerParts(List<InvokerItem> items, List<String> requestUrls) {

	public InvokerParts {
		items = List.copyOf(items);
		requestUrls = List.copyOf(requestUrls);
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

	/** Only the counts: a URL can hold the address of an external system, and a log line can show a record. */
	@Override
	public String toString() {
		return "InvokerParts[items=" + items.size() + ", requestUrls=" + requestUrls.size() + "]";
	}

}
