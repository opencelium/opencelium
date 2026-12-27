package io.opencelium.execution.engine.intake;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import io.opencelium.common.transport.JobMessage;
import io.opencelium.common.workflow.NodeType;
import io.opencelium.common.workflow.OnError;
import io.opencelium.execution.engine.shared.NodePath;

/**
 * 1 node of the workflow of a run, as the job message holds it.
 *
 * @param alias  the alias of the node
 * @param fields the JSON object of the node
 */
record WorkflowNode(String alias, Map<String, ?> fields) {

	private static final String TYPE = "type";

	private static final String CONNECTOR = "connector";

	private static final String CONDITION = "condition";

	private static final String ON_ERROR = "onError";

	/** @return each node of the workflow, in the sequence of the workflow */
	@SuppressWarnings("unchecked")
	static List<WorkflowNode> allIn(JobMessage message) {
		return message.nodes()
			.entrySet()
			.stream()
			.map(node -> new WorkflowNode(node.getKey(), (Map<String, ?>) node.getValue()))
			.toList();
	}

	/** @throws IllegalStateException when no node type has the text of the node */
	NodeType type() {
		return NodeType.of((String) fields.get(TYPE))
			.orElseThrow(() -> new IllegalStateException("The node " + alias + " has an unknown node type."));
	}

	/** @return the connector key of an {@code operation} node */
	String connector() {
		return (String) fields.get(CONNECTOR);
	}

	/**
	 * @return what a failed request of the node does to the run; {@link OnError#STOP} for a node without the field
	 * @throws IllegalStateException when the field has a value that no save accepts, or when the node sends no request. The
	 *                               message has only the alias.
	 */
	OnError onError() {
		if (!fields.containsKey(ON_ERROR)) {
			return OnError.STOP;
		}
		Optional<OnError> onError = switch (type()) {
			case OPERATION, REQUEST -> fields.get(ON_ERROR) instanceof String text ? OnError.of(text) : Optional.empty();
			case SCRIPT, IF, LOOP, PARALLEL -> Optional.empty();
		};
		return onError.orElseThrow(
				() -> new IllegalStateException("The node " + alias + " has an onError that no save accepts."));
	}

	/** @return the condition of an IF node: a text with an expression, or the object of a script */
	Object condition() {
		return fields.get(CONDITION);
	}

	/** @return the JSON Pointer of the condition of an IF node in the body of the workflow */
	String pathOfTheCondition() {
		return path() + "/" + CONDITION;
	}

	/** @return the JSON Pointer of the node in the body of the workflow */
	String path() {
		return NodePath.of(alias);
	}

	/** Only the alias: a value of a node can be a credential, and a log line shows a record. */
	@Override
	public String toString() {
		return "WorkflowNode[alias=" + alias + "]";
	}

}
