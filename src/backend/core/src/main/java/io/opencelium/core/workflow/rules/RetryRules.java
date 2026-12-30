package io.opencelium.core.workflow.rules;

import java.util.Set;

import static io.opencelium.core.workflow.rules.FieldTable.Field.necessary;

final class RetryRules {

	private static final int MIN_ATTEMPTS = 2;

	private static final int MAX_ATTEMPTS = 10;

	private static final int MIN_DELAY_SECONDS = 1;

	private static final int MAX_DELAY_SECONDS = 300;

	private static final FieldTable FIELDS = FieldTable.of(
			necessary("maxAttempts", ValueRules.wholeNumber(MIN_ATTEMPTS, MAX_ATTEMPTS)),
			necessary("delaySeconds", ValueRules.wholeNumber(MIN_DELAY_SECONDS, MAX_DELAY_SECONDS)));

	/// HTTP does not promise for these methods that a second request has no second effect.
	private static final Set<String> NOT_SAFE = Set.of("POST", "PATCH");

	private RetryRules() {
	}

	static void examine(JsonPart retry, Findings errors) {
		ValueRules.object(FIELDS::examine).accept(retry, errors);
	}

	static void notSafe(JsonPart draft, Findings findings) {
		JsonPart nodes = draft.at(WorkflowRules.NODES);
		if (!nodes.isObject()) {
			return;
		}
		nodes.children().forEach(node -> NodeRules.typeOf(node).ifPresent(type -> {
			switch (type) {
				case OPERATION, REQUEST -> {
					if (node.at(NodeRules.RETRY).isObject() && hasAMethodThatIsNotSafe(node)) {
						findings.addWarning(node.at(NodeRules.RETRY), CheckCode.RETRY_NOT_SAFE);
					}
				}
				case SCRIPT, IF, LOOP, PARALLEL -> {
				}
			}
		}));
	}

	/// In each case of the letters: a node can also send `post`, and some systems accept it.
	private static boolean hasAMethodThatIsNotSafe(JsonPart node) {
		return node.at(NodeRules.METHOD).value() instanceof String method
				&& NOT_SAFE.stream().anyMatch(method::equalsIgnoreCase);
	}

}
