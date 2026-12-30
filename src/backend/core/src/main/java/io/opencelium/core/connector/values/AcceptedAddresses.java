package io.opencelium.core.connector.values;

import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import io.opencelium.common.invoker.ConfigItem;
import io.opencelium.core.invoker.items.InvokerParts;
import io.opencelium.core.invoker.items.ItemAccess;
import io.opencelium.execution.request.MarkedAddress;
import io.opencelium.execution.request.RequestAddress;

final class AcceptedAddresses {

	private AcceptedAddresses() {
	}

	/** The addresses and the fingerprints come from 1 calculation: an invoker can have thousands of long URLs. */
	static Acceptance of(InvokerParts invoker, AddressTexts texts, Set<String> secretItems) {
		List<Optional<MarkedAddress>> found = RequestAddress.ofEach(invoker.requestUrls(),
				configOf(invoker.config(), secretItems), texts.texts(), texts.marks());
		List<String> addresses = found.stream()
			.flatMap(Optional::stream)
			.map(MarkedAddress::address)
			.distinct()
			.map(RequestAddress::text)
			.toList();
		return new Acceptance(addresses, UrlFingerprints.of(invoker.requestUrls(), found));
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
