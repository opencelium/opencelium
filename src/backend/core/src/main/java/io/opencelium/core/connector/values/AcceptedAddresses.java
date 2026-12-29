package io.opencelium.core.connector.values;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import io.opencelium.common.invoker.ConfigItem;
import io.opencelium.core.invoker.items.InvokerParts;
import io.opencelium.core.invoker.items.ItemAccess;
import io.opencelium.execution.request.RequestAddress;

final class AcceptedAddresses {

	private AcceptedAddresses() {
	}

	static List<String> of(InvokerParts invoker, Map<String, String> publicValues, Set<String> secretItems) {
		List<ConfigItem> config = configOf(invoker.config(), secretItems);
		return RequestAddress.allOf(invoker.requestUrls(), config, publicValues)
			.stream()
			.map(RequestAddress::text)
			.toList();
	}

	/**
	 * An item whose value is in the secret storage counts as protected, also when the invoker marks it as public now.
	 * The accepted addresses, a test and a run must all use this config: a URL with this secret in its host then has no
	 * address, and no request goes out.
	 */
	static List<ConfigItem> configOf(List<ConfigItem> config, Set<String> secretItems) {
		return config.stream().map(item -> secretItems.contains(item.name()) ? asSecret(item) : item).toList();
	}

	private static ConfigItem asSecret(ConfigItem item) {
		return new ConfigItem(item.name(), ItemAccess.PROTECTED.text(), null, null, null, null);
	}

	static boolean isNew(List<String> stored, List<String> after) {
		// Not Set.copyOf: it is very slow with many hosts of 1 hash code, which an OpenCelium user can choose.
		return !new HashSet<>(stored).containsAll(after);
	}

}
