package io.opencelium.core.connector.runs;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Service;

import io.opencelium.common.invoker.ConfigItem;
import io.opencelium.common.invoker.Operation;
import io.opencelium.common.secret.SecretReference;
import io.opencelium.common.transport.ConnectorData;
import io.opencelium.core.connector.shared.ConnectorProxy;
import io.opencelium.core.connector.store.ConnectorForRun;
import io.opencelium.core.connector.store.ConnectorService;
import io.opencelium.core.connector.values.ConnectorValues;
import io.opencelium.core.connector.values.StoredValues;
import io.opencelium.core.invoker.items.InvokerItems;
import io.opencelium.core.invoker.items.InvokerRunParts;
import io.opencelium.core.invoker.items.ItemAccess;
import io.opencelium.core.proxy.EffectiveProxyService;
import io.opencelium.core.proxy.ProxyForRun;

/**
 * The connectors of the nodes of a workflow at the start of a run, and the global proxy for the nodes that send a request
 * without a connector. A run uses the access levels of the owner of the
 * workflow, whoever starts it, so the access level of the sender has no effect here. This class decrypts no secret: it
 * decides which secrets the data has, and gives their secret references. The name {@code connector::runs} opens only this
 * class, {@link RunGathering} and {@link RunConnector} with its results to the dispatcher.
 */
@NamedInterface(name = "runs", propagate = false)
@Service
public final class RunConnectors {

	private final ConnectorService connectors;

	private final InvokerItems invokerItems;

	private final ConnectorValues values;

	private final EffectiveProxyService proxies;

	RunConnectors(ConnectorService connectors, InvokerItems invokerItems, ConnectorValues values,
			EffectiveProxyService proxies) {
		this.connectors = connectors;
		this.invokerItems = invokerItems;
		this.values = values;
		this.proxies = proxies;
	}

	/**
	 * Finds the data of the connectors for a run, or the reason why the run cannot use one. The owner needs the access
	 * level {@code execute} or a higher one on a connector, and no access level on its invoker, the same as for a test of
	 * the connector. A required item without a value follows the rule of the read of a connector, from the items that the
	 * invoker has now. An invoker that is gone gives no item, so its connectors miss no value and have none.
	 * <p>
	 * An invoker and the values of a connector can each have some megabytes. So 1 query gives only the access rules and
	 * the invoker keys of all connectors, and decides which of them the owner can use. Then the method reads 1 invoker at a
	 * time, and for each invoker 1 query gives its connectors, 1 connector at a time. The check of the required items and
	 * the data of a connector come from the same read. A connector that is deleted before this read is not usable. After the
	 * limit of the data, the method still examines each connector, but it keeps no more data.
	 *
	 * @param run               the state of this start, the same for each call
	 * @param connectorKeys     the connector keys of some nodes, some hundreds or less; no key makes no query
	 * @param maxNameCharacters the most characters that the names of the missing items of 1 connector can have together
	 * @return the result of each connector key of the list, by connector key
	 * @throws IllegalStateException when a stored ACL entry or the stored proxy of a connector, or the stored access of an
	 *                               item of an invoker, is unreadable
	 */
	public Map<String, RunConnector> findForRun(RunGathering run, Collection<String> connectorKeys,
			int maxNameCharacters) {
		Map<String, RunConnector> results = new HashMap<>();
		connectorKeys.forEach(key -> results.put(key, new RunConnector.NotUsable()));
		// Several connectors can have 1 invoker, and this gives 1 read for each invoker.
		Map<String, List<String>> usableByInvoker = new HashMap<>();
		connectors.invokerKeysForRun(run.owner(), connectorKeys)
			.forEach((key, invokerKey) -> usableByInvoker.computeIfAbsent(invokerKey, _ -> new ArrayList<>()).add(key));
		usableByInvoker.forEach((invokerKey, keys) -> {
			Set<String> operationIds = keys.stream()
				.flatMap(key -> run.operationIdsOf(key).stream())
				.collect(Collectors.toSet());
			InvokerRunParts invoker = invokerItems.runPartsWithoutAccessLevel(invokerKey, operationIds);
			connectors.forEachForRun(keys,
					connector -> results.put(connector.key(), resultOf(run, invoker, connector, maxNameCharacters)));
		});
		return results;
	}

	/**
	 * The global proxy for the raw request nodes, which have no connector. It comes from the same read as the one of each
	 * connector of this start that inherits it, so a change of the setting during the start never gives 1 run 2 versions.
	 *
	 * @param run the state of this start, the same as for its connectors
	 * @return the global proxy of the current tenant with the secret reference of its password; empty when the tenant has
	 *         none
	 */
	public Optional<ProxyForRun> globalProxyForRun(RunGathering run) {
		return run.globalProxy(proxies::readGlobalProxy);
	}

	private RunConnector resultOf(RunGathering run, InvokerRunParts invoker, ConnectorForRun connector,
			int maxNameCharacters) {
		StoredValues stored = connector.values();
		List<String> missing = values.show(invoker.items(), stored.texts(), stored.secretItems()).missing();
		if (!missing.isEmpty()) {
			return new RunConnector.ValuesMissing(missing).cutTo(maxNameCharacters);
		}
		RunConnector.Usable usable = usableOf(run, invoker, connector);
		return run.takes(usable) ? usable : new RunConnector.AboveLimit();
	}

	/**
	 * The data has the config of a connector test, so an item whose value is in the secret storage is protected, also when
	 * the invoker has it as a public item now. A stored text goes into the data only when its item is public in this
	 * config: the invoker can protect an item after the connector got its text, and the text is then a secret. A stored
	 * value whose item the invoker no longer has is not for the run.
	 */
	private RunConnector.Usable usableOf(RunGathering run, InvokerRunParts invoker, ConnectorForRun connector) {
		Map<String, Operation> operations = new HashMap<>(invoker.operations());
		operations.keySet().retainAll(run.operationIdsOf(connector.key()));
		List<ConfigItem> config = values.addressConfig(invoker.config(), connector.values().secretItems());
		Map<String, String> texts = connector.values().texts();
		Map<String, String> publicValues = new HashMap<>();
		Map<String, String> secretTexts = new HashMap<>();
		Map<String, SecretReference> secrets = new HashMap<>();
		for (ConfigItem item : config) {
			String name = item.name();
			if (connector.secrets().containsKey(name)) {
				secrets.put(name, connector.secrets().get(name));
			}
			else if (texts.containsKey(name) && ItemAccess.PUBLIC.text().equals(item.access())) {
				publicValues.put(name, texts.get(name));
			}
			else if (texts.containsKey(name) && ItemAccess.PROTECTED.text().equals(item.access())) {
				secretTexts.put(name, texts.get(name));
			}
		}
		ConnectorProxy stored = connector.proxy();
		Optional<ProxyForRun> proxy = proxies.effectiveProxyForRun(stored.mode(), stored.url(), stored.username(),
				connector.proxyPassword(), () -> run.globalProxy(proxies::readGlobalProxy));
		ConnectorData data = new ConnectorData(config, invoker.authentication(), publicValues,
				new HashSet<>(connector.addresses()), connector.timeoutSeconds(), connector.tlsCertificateCheck(),
				proxy.map(ProxyForRun::proxy).orElse(null), Map.of());
		return new RunConnector.Usable(data, operations, secrets, secretTexts,
				proxy.map(ProxyForRun::password).orElse(null));
	}

}
