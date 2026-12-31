package io.opencelium.core.connector.nodes;

import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Service;

import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.connector.store.ConnectorService;
import io.opencelium.core.invoker.items.InvokerItem;
import io.opencelium.core.invoker.items.InvokerItems;
import io.opencelium.core.invoker.items.ItemAccess;

@NamedInterface(name = "workflows", propagate = false)
@Service
public final class UsableConnectors {

	private final ConnectorService connectors;

	private final InvokerItems invokerItems;

	UsableConnectors(ConnectorService connectors, InvokerItems invokerItems) {
		this.connectors = connectors;
		this.invokerItems = invokerItems;
	}

	/** The result must not tell an unknown key from a connector without {@code execute}. */
	public Set<String> keysWithExecute(UserPrincipal sender, Collection<String> connectorKeys) {
		return connectors.keysWithExecute(sender, connectorKeys);
	}

	/**
	 * The sender can have no access to the invoker, so an item that is not public looks like an unknown name. The
	 * queries hold no item name: a name is a part of an expression, and the database can write its queries to its own
	 * log.
	 */
	public Map<String, Set<String>> publicItemsWithExecute(UserPrincipal sender,
			Map<String, Set<String>> itemNamesByConnector) {
		Map<String, String> invokerKeys = connectors.invokerKeysWithExecute(sender, itemNamesByConnector.keySet());
		Map<String, Set<String>> namesByInvoker = new HashMap<>();
		invokerKeys.forEach((connectorKey, invokerKey) -> namesByInvoker.computeIfAbsent(invokerKey, _ -> new HashSet<>())
			.addAll(itemNamesByConnector.get(connectorKey)));
		Map<String, Set<String>> publicNamesByInvoker = new HashMap<>();
		invokerItems.forEachWithoutAccessLevel(namesByInvoker.keySet(), (invokerKey, items) -> publicNamesByInvoker
			.put(invokerKey, inBoth(namesByInvoker.get(invokerKey), publicNamesOf(items))));
		Map<String, Set<String>> publicItems = new HashMap<>();
		invokerKeys.forEach((connectorKey, invokerKey) -> publicItems.put(connectorKey,
				inBoth(itemNamesByConnector.get(connectorKey), publicNamesByInvoker.getOrDefault(invokerKey, Set.of()))));
		return publicItems;
	}

	/**
	 * The invoker name of each connector. A connector without {@code view}, or with an invoker without {@code view},
	 * gives no name, and the result does not tell the 2 cases from an unknown key.
	 */
	public Map<String, String> invokerNamesWithView(UserPrincipal sender, Collection<String> connectorKeys) {
		Map<String, String> invokerKeys = connectors.invokerKeysWithView(sender, connectorKeys);
		Map<String, String> invokerNames = invokerItems.namesForView(sender, new HashSet<>(invokerKeys.values()));
		Map<String, String> names = new HashMap<>();
		invokerKeys.forEach((connectorKey, invokerKey) -> {
			if (invokerNames.containsKey(invokerKey)) {
				names.put(connectorKey, invokerNames.get(invokerKey));
			}
		});
		return names;
	}

	private static Set<String> publicNamesOf(List<InvokerItem> items) {
		return items.stream()
			.filter(item -> item.access() == ItemAccess.PUBLIC)
			.map(InvokerItem::name)
			.collect(Collectors.toCollection(HashSet::new));
	}

	/**
	 * The result holds the texts of {@code names} and none of {@code publicNames}, so that no text of an invoker stays
	 * in the memory. Not {@code toUnmodifiableSet}: it is very slow with many names of 1 hash code, which an OpenCelium
	 * user can choose.
	 */
	private static Set<String> inBoth(Set<String> names, Set<String> publicNames) {
		return names.stream().filter(publicNames::contains).collect(Collectors.toCollection(HashSet::new));
	}

}
