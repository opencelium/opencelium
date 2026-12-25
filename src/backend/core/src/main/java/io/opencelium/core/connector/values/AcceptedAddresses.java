package io.opencelium.core.connector.values;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import io.opencelium.common.invoker.ConfigItem;
import io.opencelium.core.invoker.items.InvokerParts;
import io.opencelium.core.invoker.items.ItemAccess;
import io.opencelium.execution.request.RequestAddress;

/**
 * The accepted addresses of a connector: the addresses of the requests of its invoker, with the public values that
 * core keeps for the connector. The address of 1 request is the rule of {@link RequestAddress}, so a protected or a
 * private item in the scheme, the host or the port of a URL gives that URL no address, and an address holds no secret.
 * An item whose value is in the secret storage counts as a protected item, also when the invoker marks the item as
 * public now: the request puts that secret into the URL, so it must not take part in an address.
 * <p>
 * An invoker can have thousands of requests, and a public value in a host gives an address text as long as the value.
 * So the public values of all requests have 1 count with 1 limit ({@link RequestAddress#allOf}): the request that goes
 * above it, and each request after it, give no address. Thus a make or a change keeps no more address text than the
 * URLs of the invoker and that limit.
 */
final class AcceptedAddresses {

	private AcceptedAddresses() {
	}

	/**
	 * @param invoker      the items and the request URLs of the invoker
	 * @param publicValues the text of each public item of the connector, by item name
	 * @param secretItems  the name of each item whose value is in the secret storage
	 * @return the address of each request as {@code scheme://host:port}, each address 1 time, in the order of its first
	 *         request: the authentication steps first and then the operations, each in the order of the invoker
	 */
	static List<String> of(InvokerParts invoker, Map<String, String> publicValues, Set<String> secretItems) {
		List<ConfigItem> config = configOf(invoker.config(), secretItems);
		return RequestAddress.allOf(invoker.requestUrls(), config, publicValues)
			.stream()
			.map(RequestAddress::text)
			.toList();
	}

	/**
	 * The config as the address rule must see it: an item whose value is in the secret storage is protected, also when
	 * the invoker marks it as public now. The make and the test of a connector both use this config, so that they see the
	 * same public items.
	 *
	 * @param config      the items of the config of the invoker
	 * @param secretItems the name of each item whose value is in the secret storage
	 * @return the items in the order of the config, with the access of each item in the secret storage as protected
	 */
	static List<ConfigItem> configOf(List<ConfigItem> config, Set<String> secretItems) {
		return config.stream().map(item -> secretItems.contains(item.name()) ? asSecret(item) : item).toList();
	}

	/** The item as the address rule must see it when its value is in the secret storage: not public. */
	private static ConfigItem asSecret(ConfigItem item) {
		return new ConfigItem(item.name(), ItemAccess.PROTECTED.text(), null, null, null, null);
	}

	/**
	 * @param stored the accepted addresses that the connector has
	 * @param after  the accepted addresses that a change would set
	 * @return {@code true} when the new addresses have an address that the stored addresses lack
	 */
	static boolean isNew(List<String> stored, List<String> after) {
		// Not Set.copyOf: an OpenCelium user can choose many hosts with 1 hash code, and only a HashSet stays fast then.
		return !new HashSet<>(stored).containsAll(after);
	}

}
