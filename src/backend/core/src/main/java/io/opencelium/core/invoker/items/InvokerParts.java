package io.opencelium.core.invoker.items;

import java.util.List;

import org.springframework.modulith.NamedInterface;

import io.opencelium.common.invoker.ConfigItem;

@NamedInterface(name = "connectors", propagate = false)
public record InvokerParts(List<InvokerItem> items, List<String> requestUrls) {

	public InvokerParts {
		items = List.copyOf(items);
		requestUrls = List.copyOf(requestUrls);
	}

	public List<ConfigItem> config() {
		return items.stream()
			.map(item -> new ConfigItem(item.name(), item.access().text(), null, null, null, null))
			.toList();
	}

	/** Only the counts: a URL can hold the address of an external system, and a log line can show this text. */
	@Override
	public String toString() {
		return "InvokerParts[items=" + items.size() + ", requestUrls=" + requestUrls.size() + "]";
	}

}
