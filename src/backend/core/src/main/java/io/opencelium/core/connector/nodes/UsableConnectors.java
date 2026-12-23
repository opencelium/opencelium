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

/**
 * The connectors that an OpenCelium user can use in a node of a workflow, and the public items that the expressions of
 * such a node can name. The name {@code connector::workflows} opens only this class to the workflow feature.
 */
@NamedInterface(name = "workflows", propagate = false)
@Service
public final class UsableConnectors {

	private final ConnectorService connectors;

	private final InvokerItems invokerItems;

	UsableConnectors(ConnectorService connectors, InvokerItems invokerItems) {
		this.connectors = connectors;
		this.invokerItems = invokerItems;
	}

	/**
	 * The connector keys of the list on which the sender has the access level {@code execute} or a higher one. A key
	 * that no connector of the current tenant has, a connector without an access level for the sender and a connector
	 * with only {@code view} are not in the result, so the caller cannot tell these 3 cases apart. The result holds
	 * only connector keys and no other field of a connector. The read is 1 query for all keys.
	 *
	 * @param sender        the OpenCelium user who sends the request
	 * @param connectorKeys the connector keys of the nodes
	 * @return each key of the list with {@code execute} for the sender; empty when there is none
	 */
	public Set<String> keysWithExecute(UserPrincipal sender, Collection<String> connectorKeys) {
		return connectors.keysWithExecute(sender, connectorKeys);
	}

	/**
	 * The names among the given ones that are public items of the invoker of each connector, for the placeholders in the
	 * expressions of a workflow. The sender needs the access level {@code execute} or a higher one on the connector, and no
	 * access level on its invoker. A name is case-sensitive. A protected item, a private item and a name that no item has
	 * look the same in the result, and the result holds no name that the caller did not give. The read is 1 query for all
	 * connectors and 1 query for all their invokers. It gets the items of 1 invoker at a time and keeps only the given
	 * names among them, because the items of all invokers together can be too large for the memory. The queries hold no
	 * item name: a name is a part of an expression, and the database can write its queries to its own log.
	 *
	 * @param sender               the OpenCelium user who sends the request
	 * @param itemNamesByConnector the item names in the expressions of the nodes of each connector, by connector key
	 * @return the given names that are public items, by connector key, for each connector of the map with {@code execute} for
	 *         the sender; empty names for a connector without a public item among them. A key that no connector of the
	 *         current tenant has and a connector without {@code execute} are not in the map.
	 * @throws IllegalStateException when the stored access of an item of an invoker is unreadable
	 */
	public Map<String, Set<String>> publicItemsWithExecute(UserPrincipal sender,
			Map<String, Set<String>> itemNamesByConnector) {
		Map<String, String> invokerKeys = connectors.invokerKeysWithExecute(sender, itemNamesByConnector.keySet());
		// Several connectors can have 1 invoker, and the read gives each invoker only 1 time.
		Map<String, Set<String>> namesByInvoker = new HashMap<>();
		invokerKeys.forEach((connectorKey, invokerKey) -> namesByInvoker.computeIfAbsent(invokerKey, _ -> new HashSet<>())
			.addAll(itemNamesByConnector.get(connectorKey)));
		Map<String, Set<String>> publicNamesByInvoker = new HashMap<>();
		invokerItems.forEachWithoutAccessLevel(namesByInvoker.keySet(), (invokerKey, items) -> publicNamesByInvoker
			.put(invokerKey, inBoth(namesByInvoker.get(invokerKey), publicNamesOf(items))));
		Map<String, Set<String>> publicItems = new HashMap<>();
		// The invoker of a connector can be gone, and then no name is a public item.
		invokerKeys.forEach((connectorKey, invokerKey) -> publicItems.put(connectorKey,
				inBoth(itemNamesByConnector.get(connectorKey), publicNamesByInvoker.getOrDefault(invokerKey, Set.of()))));
		return publicItems;
	}

	private static Set<String> publicNamesOf(List<InvokerItem> items) {
		return items.stream()
			.filter(item -> item.access() == ItemAccess.PUBLIC)
			.map(InvokerItem::name)
			.collect(Collectors.toCollection(HashSet::new));
	}

	/**
	 * The names that are public. The result holds the texts of {@code names} and none of {@code publicNames}, so that it
	 * keeps nothing of an invoker in the memory. An OpenCelium user can choose many names with 1 hash code, in a workflow
	 * and in an invoker. A {@link HashSet} of texts stays fast with them, and an unmodifiable set of the JDK does not.
	 */
	private static Set<String> inBoth(Set<String> names, Set<String> publicNames) {
		return names.stream().filter(publicNames::contains).collect(Collectors.toCollection(HashSet::new));
	}

}
