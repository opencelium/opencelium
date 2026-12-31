package io.opencelium.core.connector.runs;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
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
import io.opencelium.core.connector.variables.ConnectionFields;
import io.opencelium.core.connector.variables.ConnectorReferences;
import io.opencelium.core.connector.variables.FilledConnector;
import io.opencelium.core.connector.variables.ReferenceValues;
import io.opencelium.core.invoker.items.InvokerItems;
import io.opencelium.core.invoker.items.InvokerRunParts;
import io.opencelium.core.invoker.items.ItemAccess;
import io.opencelium.core.proxy.EffectiveProxyService;
import io.opencelium.core.proxy.ProxyForRun;

@NamedInterface(name = "runs", propagate = false)
@Service
public final class RunConnectors {

	private final ConnectorService connectors;

	private final InvokerItems invokerItems;

	private final ConnectorValues values;

	private final ConnectorReferences references;

	private final EffectiveProxyService proxies;

	RunConnectors(ConnectorService connectors, InvokerItems invokerItems, ConnectorValues values,
			ConnectorReferences references, EffectiveProxyService proxies) {
		this.connectors = connectors;
		this.invokerItems = invokerItems;
		this.values = values;
		this.references = references;
		this.proxies = proxies;
	}

	/**
	 * Reads 1 invoker and 1 connector at a time, because each can have some megabytes. Above the limit of the data, it
	 * still examines each connector: a reason of a connector goes into the run record in place of the limit.
	 */
	public Map<String, RunConnector> findForRun(RunGathering run, Collection<String> connectorKeys,
			int maxNameCharacters) {
		Map<String, RunConnector> results = new HashMap<>();
		connectorKeys.forEach(key -> results.put(key, new RunConnector.NotUsable()));
		// For all connectors of the run and not only for these keys, so that 1 query reads the global variables.
		ReferenceValues referenceValues = run.referenceValues(() -> references
			.readForRun(connectors.globalVariablesForRun(run.owner(), run.connectorKeys()), run::takes));
		Map<String, List<String>> usableByInvoker = new HashMap<>();
		connectors.invokerKeysForRun(run.owner(), connectorKeys)
			.forEach((key, invokerKey) -> usableByInvoker.computeIfAbsent(invokerKey, _ -> new ArrayList<>()).add(key));
		usableByInvoker.forEach((invokerKey, keys) -> {
			Set<String> operationIds = keys.stream()
				.flatMap(key -> run.operationIdsOf(key).stream())
				.collect(Collectors.toSet());
			InvokerRunParts invoker = invokerItems.runPartsWithoutAccessLevel(invokerKey, operationIds);
			connectors.forEachForRun(keys, connector -> results.put(connector.key(),
					resultOf(run, referenceValues, invoker, connector, maxNameCharacters)));
		});
		return results;
	}

	public Optional<ProxyForRun> globalProxyForRun(RunGathering run) {
		return run.globalProxy(proxies::readGlobalProxy);
	}

	private RunConnector resultOf(RunGathering run, ReferenceValues referenceValues, InvokerRunParts invoker,
			ConnectorForRun connector, int maxNameCharacters) {
		StoredValues stored = connector.values();
		List<String> missing = values.show(invoker.items(), stored.texts(), stored.secretItems()).missing();
		ConnectionFields connection = new ConnectionFields(connector.tlsCertificateCheck(), connector.proxy().mode(),
				connector.addresses());
		return switch (references.fillForRun(referenceValues, connector.owner(), invoker.items(), stored.texts(),
				connection, run.freeBytes())) {
			case FilledConnector.Refused(String item, String name) ->
				new RunConnector.GlobalVariableNotUsable(item, name).cutTo(maxNameCharacters);
			case FilledConnector.Filled _, FilledConnector.AboveLimit _ when !missing.isEmpty() ->
				new RunConnector.ValuesMissing(missing).cutTo(maxNameCharacters);
			case FilledConnector.Filled filled -> {
				RunConnector.Usable usable = usableOf(run, invoker, connector, filled);
				yield run.takes(usable) ? usable : new RunConnector.AboveLimit();
			}
			case FilledConnector.AboveLimit _ -> {
				run.takesNoMore();
				yield new RunConnector.AboveLimit();
			}
		};
	}

	private RunConnector.Usable usableOf(RunGathering run, InvokerRunParts invoker, ConnectorForRun connector,
			FilledConnector.Filled filled) {
		Map<String, Operation> operations = new HashMap<>(invoker.operations());
		operations.keySet().retainAll(run.operationIdsOf(connector.key()));
		List<ConfigItem> config = values.addressConfig(invoker.config(), connector.values().secretItems());
		Map<String, String> texts = connector.values().texts();
		Map<String, String> secretTexts = new HashMap<>();
		Map<String, SecretReference> secrets = new HashMap<>();
		for (ConfigItem item : config) {
			String name = item.name();
			if (connector.secrets().containsKey(name)) {
				secrets.put(name, connector.secrets().get(name));
			}
			else if (filled.secrets().containsKey(name)) {
				secrets.put(name, filled.secrets().get(name));
			}
			else if (texts.containsKey(name) && ItemAccess.PROTECTED.text().equals(item.access())) {
				// The item was public when the connector got the text. It must not go into the job message as plaintext
				// now.
				secretTexts.put(name, texts.get(name));
			}
		}
		ConnectorProxy stored = connector.proxy();
		Optional<ProxyForRun> proxy = proxies.effectiveProxyForRun(stored.mode(), stored.url(), stored.username(),
				connector.proxyPassword(), () -> run.globalProxy(proxies::readGlobalProxy));
		ConnectorData data = new ConnectorData(config, invoker.authentication(), filled.publicValues(),
				filled.addresses(), connector.timeoutSeconds(), connector.tlsCertificateCheck(),
				proxy.map(ProxyForRun::proxy).orElse(null), connector.limits(), invoker.refusalRules(), Map.of());
		return new RunConnector.Usable(data, operations, secrets, secretTexts,
				proxy.map(ProxyForRun::password).orElse(null));
	}

}
