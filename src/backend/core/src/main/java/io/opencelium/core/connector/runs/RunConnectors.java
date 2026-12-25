package io.opencelium.core.connector.runs;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Service;

import io.opencelium.core.authz.RunOwner;
import io.opencelium.core.connector.store.ConnectorService;
import io.opencelium.core.connector.values.ConnectorValues;
import io.opencelium.core.connector.values.StoredValues;
import io.opencelium.core.invoker.items.InvokerItem;
import io.opencelium.core.invoker.items.InvokerItems;

/**
 * The connectors of the nodes of a workflow at the start of a run. A run uses the access levels of the owner of the
 * workflow, whoever starts it, so the access level of the sender has no effect here. The name {@code connector::runs}
 * opens only this class and {@link RunConnector} with its results to the feature that starts the runs.
 */
@NamedInterface(name = "runs", propagate = false)
@Service
public final class RunConnectors {

	private final ConnectorService connectors;

	private final InvokerItems invokerItems;

	private final ConnectorValues values;

	RunConnectors(ConnectorService connectors, InvokerItems invokerItems, ConnectorValues values) {
		this.connectors = connectors;
		this.invokerItems = invokerItems;
		this.values = values;
	}

	/**
	 * Finds the connectors for a run, or the reason why the run cannot use one. The owner needs the access level
	 * {@code execute} or a higher one on a connector, and no access level on its invoker, the same as for a test of the
	 * connector. A required item without a value follows the rule of the read of a connector, from the items that the
	 * invoker has now. An invoker that is gone gives no item, so its connectors miss no value.
	 * <p>
	 * An invoker and the values of a connector can each have some megabytes. So 1 query gives only the access rules and
	 * the invoker keys of all connectors, and decides which of them the owner can use. Then 1 query gives the items of
	 * their invokers, 1 invoker at a time, and for each invoker 1 query gives the values of its connectors, 1 connector at
	 * a time. The result keeps only the first names of the missing items. A connector that is deleted between these
	 * queries keeps the result of the first one: the owner can use it, and no value is missing.
	 * <p>
	 * The read of the invokers stays open while the values of the connectors are read, so that no list of items waits in
	 * the memory. So the caller must limit the number of the keys, or this read stays open for too long.
	 *
	 * @param owner             the owner of the workflow, as the access control read it for this run
	 * @param connectorKeys     the connector keys of some nodes, some hundreds or less; no key makes no query
	 * @param maxNameCharacters the most characters that the names of the missing items of 1 connector can have together
	 * @return the result of each connector key of the list, by connector key
	 * @throws IllegalStateException when a stored ACL entry of a connector or the stored access of an item of an invoker is
	 *                               unreadable
	 */
	public Map<String, RunConnector> findForRun(RunOwner owner, Collection<String> connectorKeys,
			int maxNameCharacters) {
		Map<String, RunConnector> results = new HashMap<>();
		connectorKeys.forEach(key -> results.put(key, new RunConnector.NotUsable()));
		// Several connectors can have 1 invoker, and the read gives each invoker only 1 time.
		Map<String, List<String>> usableByInvoker = new HashMap<>();
		connectors.invokerKeysForRun(owner, connectorKeys).forEach((key, invokerKey) -> {
			results.put(key, new RunConnector.Usable());
			usableByInvoker.computeIfAbsent(invokerKey, _ -> new ArrayList<>()).add(key);
		});
		invokerItems.forEachWithoutAccessLevel(usableByInvoker.keySet(),
				(invokerKey, items) -> connectors.forEachValuesForRun(usableByInvoker.get(invokerKey),
						(key, stored) -> results.put(key, resultOf(items, stored, maxNameCharacters))));
		return results;
	}

	private RunConnector resultOf(List<InvokerItem> items, StoredValues stored, int maxNameCharacters) {
		List<String> missing = values.show(items, stored.texts(), stored.secretItems()).missing();
		return missing.isEmpty() ? new RunConnector.Usable()
				: new RunConnector.ValuesMissing(missing).cutTo(maxNameCharacters);
	}

}
