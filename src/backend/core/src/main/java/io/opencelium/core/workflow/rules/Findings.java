package io.opencelium.core.workflow.rules;

import java.util.ArrayList;
import java.util.List;

/**
 * Collects the errors and the warnings of 1 workflow, {@value #MAX_FINDINGS} or less of each, and ignores each one
 * after that. It gives each of them the alias of its node and the JSON Pointer (RFC 6901) of its part.
 * <p>
 * A body can have a few long keys around many small errors, and each JSON Pointer repeats these keys. So the result
 * takes no more errors and warnings when their JSON Pointers have more than {@value #MAX_PATH_CHARACTERS} characters
 * together. Without this limit, a body of a few MB could give a response of 1 GB. The errors come first, because only
 * an error refuses a workflow: a warning never takes the space of an error.
 */
final class Findings {

	static final int MAX_FINDINGS = 100;

	static final int MAX_PATH_CHARACTERS = 1_000_000;

	/** The number of steps from the body to a node or to an entry of the order: the draft, its field, and 1 more. */
	private static final int STEPS_OF_A_NODE = 3;

	private final List<Finding> errors = new ArrayList<>();

	private final List<Finding> warnings = new ArrayList<>();

	private int pathCharactersOfTheErrors;

	/** Adds an error, which refuses the workflow. */
	void add(JsonPart part, CheckCode code) {
		if (isFull()) {
			return;
		}
		Finding error = findingOf(part, code);
		errors.add(error);
		pathCharactersOfTheErrors += error.path().length();
	}

	/** @return {@code true} when the result takes no more errors, so that a rule has no reason to look for more */
	boolean isFull() {
		return errors.size() >= MAX_FINDINGS || pathCharactersOfTheErrors > MAX_PATH_CHARACTERS;
	}

	/** Adds a warning, which does not refuse the workflow. */
	void addWarning(JsonPart part, CheckCode code) {
		if (warnings.size() < MAX_FINDINGS) {
			warnings.add(findingOf(part, code));
		}
	}

	/** @return the errors and the warnings, each in the order in which the rules found them */
	CheckResult toResult() {
		List<Finding> warningsWithSpace = new ArrayList<>();
		int pathCharacters = pathCharactersOfTheErrors;
		for (Finding warning : warnings) {
			if (pathCharacters > MAX_PATH_CHARACTERS) {
				break;
			}
			warningsWithSpace.add(warning);
			pathCharacters += warning.path().length();
		}
		return new CheckResult(errors, warningsWithSpace);
	}

	private static Finding findingOf(JsonPart part, CheckCode code) {
		return new Finding(aliasOf(part), pointer(part.steps()), code);
	}

	/**
	 * @return the alias of the node that is or holds the part, or of the node that the entry of the part in the order
	 * names; {@code null} for each other part, and for an entry that names no node of the workflow
	 */
	private static String aliasOf(JsonPart part) {
		List<JsonPart> path = part.path();
		if (path.size() < STEPS_OF_A_NODE || !WorkflowRules.DRAFT.equals(path.getFirst().step())) {
			return null;
		}
		return switch (String.valueOf(path.get(1).step())) {
			case WorkflowRules.NODES -> String.valueOf(path.get(STEPS_OF_A_NODE - 1).step());
			case WorkflowRules.ORDER -> OrderRules.aliasOf(part, path.getFirst().at(WorkflowRules.NODES));
			default -> null;
		};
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
