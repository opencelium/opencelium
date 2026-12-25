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
 * The last saved version of a workflow for its start: what the run record shows of it, what the checks before the run
 * examine, and what the engine needs of it. Each part comes from the same read of the workflow, so a later change of the
 * workflow does not change it.
 *
 * @param workflow        the key, the name and the revision number of the workflow
 * @param ownerId         the user ID of the owner; the run uses the access levels of this OpenCelium user, whoever
 *                        starts it
 * @param connectors      the use of a connector by each node with one, also by a node in a block of another node; empty
 *                        when no node has a connector
 * @param globalVariables each reference to a global variable in a text of a node, also of a node in a block of another
 *                        node, and 1 time for each name in a text; empty when no node names a global variable
 * @param nodes           the JSON object of each node by its alias, in the order of the last save
 * @param order           the order of the workflow
 * @param settings        the settings that the run uses, calculated from the choices of the workflow at the time of the
 *                        start
 */
public record WorkflowForStart(WorkflowRevision workflow, String ownerId, List<ConnectorUse> connectors,
		List<GlobalVariableReference> globalVariables, Map<String, Object> nodes, List<OrderEntry> order,
		RunSettings settings) {

	/** The field of a node with its node type. */
	private static final String TYPE = "type";

	public WorkflowForStart {
		Objects.requireNonNull(workflow, "workflow");
		Objects.requireNonNull(ownerId, "ownerId");
		Objects.requireNonNull(settings, "settings");
		connectors = List.copyOf(connectors);
		globalVariables = List.copyOf(globalVariables);
		nodes = Collections.unmodifiableMap(new LinkedHashMap<>(nodes));
		order = List.copyOf(order);
	}

	/** @return {@code true} when a node sends a request without a connector, also a node in a block of another node */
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
