package io.opencelium.common.transport;

import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import org.jspecify.annotations.Nullable;

import io.opencelium.common.invoker.Operation;
import io.opencelium.common.tenant.TenantId;
import io.opencelium.common.workflow.OrderEntry;

/**
 * The engine asks core for nothing after this message, so it must have all data of the run. {@code startedBy} is only
 * the kind of the sender, never the name of a person.
 */
public record JobMessage(String run, TenantId tenant, String startedBy, Instant startBefore, Map<String, Object> nodes,
		List<OrderEntry> order, Map<String, ConnectorData> connectors, Map<String, Operation> operations,
		Map<String, GlobalVariableData> globalVariables, ProxyData globalProxy, RunSettings settings, RunLimits limits,
		@Nullable RunStartData startData) {

	public JobMessage {
		Objects.requireNonNull(run, "run");
		Objects.requireNonNull(tenant, "tenant");
		Objects.requireNonNull(startedBy, "startedBy");
		Objects.requireNonNull(startBefore, "startBefore");
		Objects.requireNonNull(settings, "settings");
		Objects.requireNonNull(limits, "limits");
		// Not Map.copyOf: the copies must keep the order, and stay fast when many aliases or names have 1 hash code.
		nodes = Collections.unmodifiableMap(new LinkedHashMap<>(nodes));
		order = List.copyOf(order);
		connectors = Collections.unmodifiableMap(new LinkedHashMap<>(connectors));
		operations = Collections.unmodifiableMap(new LinkedHashMap<>(operations));
		globalVariables = Collections.unmodifiableMap(new LinkedHashMap<>(globalVariables));
	}

	public JobMessage(String run, TenantId tenant, String startedBy, Instant startBefore, Map<String, Object> nodes,
			List<OrderEntry> order, Map<String, ConnectorData> connectors, Map<String, Operation> operations,
			Map<String, GlobalVariableData> globalVariables, ProxyData globalProxy, RunSettings settings,
			RunLimits limits) {
		this(run, tenant, startedBy, startBefore, nodes, order, connectors, operations, globalVariables, globalProxy,
				settings, limits, null);
	}

	/**
	 * Without the nodes and the values: a value of a node can be a credential, and a log line can show the text of a
	 * record.
	 */
	@Override
	public String toString() {
		return "JobMessage[run=" + run + ", tenant=" + tenant + ", startBefore=" + startBefore + ", nodes="
				+ nodes.size() + "]";
	}

}
