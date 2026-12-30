package io.opencelium.execution.engine.intake;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.jspecify.annotations.Nullable;

import io.opencelium.common.transport.JobMessage;
import io.opencelium.common.workflow.NodeType;
import io.opencelium.common.workflow.OnError;
import io.opencelium.execution.engine.shared.NodePath;
import io.opencelium.execution.node.NodeRetry;

record WorkflowNode(String alias, Map<String, ?> fields) {

	private static final String TYPE = "type";

	private static final String CONNECTOR = "connector";

	private static final String CONDITION = "condition";

	private static final String ITEMS = "items";

	private static final String ON_ERROR = "onError";

	private static final String CONCURRENCY = "concurrency";

	private static final int MAX_CONCURRENCY = 50;

	private static final String TIMEOUT_SECONDS = "timeoutSeconds";

	private static final int MAX_TIMEOUT_SECONDS = 300;

	private static final String RETRY = "retry";

	private static final String MAX_ATTEMPTS = "maxAttempts";

	private static final int LOWEST_MAX_ATTEMPTS = 2;

	private static final int HIGHEST_MAX_ATTEMPTS = 10;

	private static final String DELAY_SECONDS = "delaySeconds";

	private static final int MAX_DELAY_SECONDS = 300;

	@SuppressWarnings("unchecked")
	static List<WorkflowNode> allIn(JobMessage message) {
		return message.nodes()
			.entrySet()
			.stream()
			.map(node -> new WorkflowNode(node.getKey(), (Map<String, ?>) node.getValue()))
			.toList();
	}

	NodeType type() {
		return NodeType.of((String) fields.get(TYPE))
			.orElseThrow(() -> new IllegalStateException("The node " + alias + " has an unknown node type."));
	}

	String connector() {
		return (String) fields.get(CONNECTOR);
	}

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

	Object condition() {
		return fields.get(CONDITION);
	}

	String pathOfTheCondition() {
		return path() + "/" + CONDITION;
	}

	Object items() {
		return fields.get(ITEMS);
	}

	String pathOfTheItems() {
		return path() + "/" + ITEMS;
	}

	int concurrency() {
		if (!fields.containsKey(CONCURRENCY)) {
			return 1;
		}
		if (fields.get(CONCURRENCY) instanceof Integer rounds && rounds >= 1 && rounds <= MAX_CONCURRENCY) {
			return rounds;
		}
		throw new IllegalStateException("The node " + alias + " has a concurrency that no save accepts.");
	}

	@Nullable Duration timeLimit() {
		if (!fields.containsKey(TIMEOUT_SECONDS)) {
			return null;
		}
		if (sendsARequest() && fields.get(TIMEOUT_SECONDS) instanceof Integer seconds && seconds >= 1
				&& seconds <= MAX_TIMEOUT_SECONDS) {
			return Duration.ofSeconds(seconds);
		}
		throw new IllegalStateException("The node " + alias + " has a time limit that no save accepts.");
	}

	@Nullable NodeRetry retry() {
		if (!fields.containsKey(RETRY)) {
			return null;
		}
		if (sendsARequest() && fields.get(RETRY) instanceof Map<?, ?> retry
				&& retry.keySet().equals(Set.of(MAX_ATTEMPTS, DELAY_SECONDS))
				&& retry.get(MAX_ATTEMPTS) instanceof Integer attempts && attempts >= LOWEST_MAX_ATTEMPTS
				&& attempts <= HIGHEST_MAX_ATTEMPTS && retry.get(DELAY_SECONDS) instanceof Integer seconds
				&& seconds >= 1 && seconds <= MAX_DELAY_SECONDS) {
			return new NodeRetry(attempts, Duration.ofSeconds(seconds));
		}
		throw new IllegalStateException("The node " + alias + " has a retry that no save accepts.");
	}

	private boolean sendsARequest() {
		return switch (type()) {
			case OPERATION, REQUEST -> true;
			case SCRIPT, IF, LOOP, PARALLEL -> false;
		};
	}

	String path() {
		return NodePath.of(alias);
	}

	/** Only the alias: a value of a node can be a credential, and a log line can show the text of a record. */
	@Override
	public String toString() {
		return "WorkflowNode[alias=" + alias + "]";
	}

}
