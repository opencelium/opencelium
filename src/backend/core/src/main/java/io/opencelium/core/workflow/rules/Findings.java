package io.opencelium.core.workflow.rules;

import java.util.ArrayList;
import java.util.List;

/**
 * Collects the errors of 1 workflow, {@value #MAX_FINDINGS} or less, and ignores each error after that. It gives each
 * error the alias of its node and the JSON Pointer (RFC 6901) of its part.
 * <p>
 * A body can have a few long keys around many small errors, and each JSON Pointer repeats these keys. So the collector
 * also stops when its JSON Pointers have more than {@value #MAX_PATH_CHARACTERS} characters together. Without this
 * limit, a body of a few MB could give a response of 1 GB.
 */
final class Findings {

	static final int MAX_FINDINGS = 100;

	static final int MAX_PATH_CHARACTERS = 1_000_000;

	/** The number of steps from the body to a node: the draft, the nodes and the alias. */
	private static final int STEPS_OF_A_NODE = 3;

	private final List<Finding> findings = new ArrayList<>();

	private int pathCharacters;

	void add(JsonPart part, CheckCode code) {
		if (findings.size() >= MAX_FINDINGS || pathCharacters > MAX_PATH_CHARACTERS) {
			return;
		}
		List<String> steps = part.steps();
		String path = pointer(steps);
		findings.add(new Finding(aliasOf(steps), path, code));
		pathCharacters += path.length();
	}

	/** @return the errors in the order in which the rules found them */
	List<Finding> toList() {
		return List.copyOf(findings);
	}

	/** @return the alias of the node that is or holds the part; {@code null} for a part outside the nodes */
	private static String aliasOf(List<String> steps) {
		boolean inANode = steps.size() >= STEPS_OF_A_NODE && steps.get(0).equals(WorkflowRules.DRAFT)
				&& steps.get(1).equals(WorkflowRules.NODES);
		return inANode ? steps.get(STEPS_OF_A_NODE - 1) : null;
	}

	/** In a JSON Pointer, {@code ~} is {@code ~0} and {@code /} is {@code ~1}, so that a key stays 1 step. */
	private static String pointer(List<String> steps) {
		StringBuilder pointer = new StringBuilder();
		for (String step : steps) {
			pointer.append('/').append(step.replace("~", "~0").replace("/", "~1"));
		}
		return pointer.toString();
	}

}
