package io.opencelium.core.workflow;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import io.opencelium.common.transport.RunSettings;
import io.opencelium.common.workflow.NodeType;
import io.opencelium.common.workflow.OrderEntry;

/**
 * Examine {@code connectors} and {@code globalVariables} for the owner at each turn: a run uses them with the access
 * levels of the owner, whoever starts it, and these levels can change after the save and while the run waits.
 */
public record WorkflowForStart(WorkflowRevision workflow, String ownerId, List<ConnectorUse> connectors,
		List<GlobalVariableReference> globalVariables, List<OpenPlace> openPlaces, Map<String, Object> nodes,
		List<OrderEntry> order, RunSettings settings) {

	private static final String TYPE = "type";

	public WorkflowForStart {
		Objects.requireNonNull(workflow, "workflow");
		Objects.requireNonNull(ownerId, "ownerId");
		Objects.requireNonNull(settings, "settings");
		connectors = List.copyOf(connectors);
		globalVariables = List.copyOf(globalVariables);
		// Not Map.copyOf: it loses the order, and it becomes slow when many aliases have 1 hash code.
		nodes = Collections.unmodifiableMap(new LinkedHashMap<>(nodes));
		order = List.copyOf(order);
	}

	public WorkflowForStart(WorkflowRevision workflow, String ownerId, List<ConnectorUse> connectors,
			List<GlobalVariableReference> globalVariables, Map<String, Object> nodes, List<OrderEntry> order,
			RunSettings settings) {
		this(workflow, ownerId, connectors, globalVariables, List.of(), nodes, order, settings);
	}

	public boolean hasRawRequest() {
		return nodes.values().stream().anyMatch(WorkflowForStart::isRawRequest);
	}

	private static boolean isRawRequest(Object node) {
		return node instanceof Map<?, ?> fields && fields.get(TYPE) instanceof String type
				&& NodeType.of(type).filter(NodeType.REQUEST::equals).isPresent();
	}

	/** Without the user ID and the nodes: a log line can show the text of a record. */
	@Override
	public String toString() {
		return "WorkflowForStart[workflow=" + workflow + ", connectors=" + connectors.size() + "]";
	}

}
