package io.opencelium.common.transport;

import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import io.opencelium.common.invoker.Operation;
import io.opencelium.common.tenant.TenantId;
import io.opencelium.common.workflow.OrderEntry;

/**
 * The data that core gives the engine for 1 run, 1 time, at the start of the run. The engine asks core for nothing after
 * it, so a later change of the workflow, of a connector or of a setting changes no open run.
 *
 * @param run             the run ID, the same as in the {@link JobMessageStart} of the bytes
 * @param tenant          the tenant of the workflow
 * @param startedBy       the kind of the sender, as the run record has it, for example {@code user}; never the name of
 *                        a person
 * @param startBefore     the latest start time: at this time and after it, no engine starts the run
 * @param nodes           the JSON object of each node, by its alias, as the workflow holds it. A value in it is a
 *                        {@link Map}, a {@link List}, a {@link String}, a {@link Number}, a {@link Boolean} or
 *                        {@code null}
 * @param order           the order of the workflow
 * @param connectors      the data of each connector that a node uses, by connector key
 * @param operations      the operation of the invoker that a node names, by the alias of the node, for its pagination
 *                        with the start value and for its error conditions; nothing for a node without such an
 *                        operation
 * @param globalVariables the data of each global variable that a node names, by the name of the global variable
 * @param globalProxy     the global proxy of the tenant for the raw request nodes, with its password for the place
 *                        {@link CiphertextPlace#ofGlobalProxyPassword}; {@code null} when the tenant has none, and
 *                        when the workflow has no raw request node, not even in a block of another node
 * @param settings        the applied settings of the workflow
 * @param limits          the limits of the run
 */
public record JobMessage(String run, TenantId tenant, String startedBy, Instant startBefore, Map<String, Object> nodes,
		List<OrderEntry> order, Map<String, ConnectorData> connectors, Map<String, Operation> operations,
		Map<String, GlobalVariableData> globalVariables, ProxyData globalProxy, RunSettings settings, RunLimits limits) {

	/** The copies of the maps keep the order, and they stay fast when many aliases have 1 hash code. */
	public JobMessage {
		Objects.requireNonNull(run, "run");
		Objects.requireNonNull(tenant, "tenant");
		Objects.requireNonNull(startedBy, "startedBy");
		Objects.requireNonNull(startBefore, "startBefore");
		Objects.requireNonNull(settings, "settings");
		Objects.requireNonNull(limits, "limits");
		nodes = Collections.unmodifiableMap(new LinkedHashMap<>(nodes));
		order = List.copyOf(order);
		connectors = Collections.unmodifiableMap(new LinkedHashMap<>(connectors));
		operations = Collections.unmodifiableMap(new LinkedHashMap<>(operations));
	}

	/** The data of a run without a global variable and without a global proxy. */
	public JobMessage(String run, TenantId tenant, String startedBy, Instant startBefore, Map<String, Object> nodes,
			List<OrderEntry> order, Map<String, ConnectorData> connectors, Map<String, Operation> operations,
			RunSettings settings, RunLimits limits) {
		this(run, tenant, startedBy, startBefore, nodes, order, connectors, operations, Map.of(), null, settings, limits);
	}

	/** Only the number of nodes: a value of a node can be a credential, and a log line can show the text of a record. */
	@Override
	public String toString() {
		return "JobMessage[run=" + run + ", tenant=" + tenant + ", startBefore=" + startBefore + ", nodes="
				+ nodes.size() + "]";
	}

}
