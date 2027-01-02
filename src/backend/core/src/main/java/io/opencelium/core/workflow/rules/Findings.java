package io.opencelium.core.workflow.rules;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;

final class Findings {

	static final int MAX_FINDINGS = 100;

	/**
	 * Each JSON Pointer repeats the keys around its part: without this limit, a body of a few MB with long keys could
	 * give a response of 1 GB.
	 */
	static final int MAX_PATH_CHARACTERS = 1_000_000;

	private static final int STEPS_OF_A_NODE = 3;

	private final List<Finding> errors = new ArrayList<>();

	private final List<Finding> warnings = new ArrayList<>();

	private int pathCharactersOfTheErrors;

	private int pathCharactersOfTheWarnings;

	private final Predicate<JsonPart> unchanged;

	private final Set<CheckCode> errorsAtEachNode;

	private final boolean takesErrors;

	/** The comparison reads the full node, and each text of a node can have a finding. */
	private final Map<Object, Boolean> unchangedByAlias = new HashMap<>();

	Findings(Predicate<JsonPart> unchanged, Set<CheckCode> errorsAtEachNode) {
		this(unchanged, errorsAtEachNode, true);
	}

	private Findings(Predicate<JsonPart> unchanged, Set<CheckCode> errorsAtEachNode, boolean takesErrors) {
		this.unchanged = unchanged;
		this.errorsAtEachNode = Set.copyOf(errorsAtEachNode);
		this.takesErrors = takesErrors;
	}

	static Findings ofAStoredWorkflow() {
		return new Findings(_ -> true, Set.of(), false);
	}

	void add(JsonPart part, CheckCode code) {
		addError(part, code, code.message(), null, null);
	}

	void add(JsonPart part, CheckCode code, String message) {
		addError(part, code, message, null, null);
	}

	void add(JsonPart part, CheckCode code, int position) {
		addError(part, code, code.message(), position, null);
	}

	void addSyntaxError(JsonPart code, String message, Integer line) {
		addError(code, CheckCode.SCRIPT_SYNTAX, message, null, line);
	}

	private void addError(JsonPart part, CheckCode code, String message, Integer position, Integer line) {
		if (isFull()) {
			return;
		}
		Finding error = findingOf(part, code, message, position, line, null);
		errors.add(error);
		pathCharactersOfTheErrors += error.path().length();
	}

	boolean isFull() {
		return !takesErrors || isAtTheLimit(errors.size(), pathCharactersOfTheErrors);
	}

	boolean isFullOfWarnings() {
		return isAtTheLimit(warnings.size(), pathCharactersOfTheWarnings);
	}

	static boolean isAtTheLimit(int findings, int pathCharacters) {
		return findings >= MAX_FINDINGS || pathCharacters > MAX_PATH_CHARACTERS;
	}

	void addWarning(JsonPart part, CheckCode code) {
		addWarning(part, code, code.message(), null, null);
	}

	void addWarning(JsonPart part, CheckCode code, String message) {
		addWarning(part, code, message, null, null);
	}

	void addOpenPlace(JsonPart part, OpenPlaceCause cause) {
		addWarning(part, CheckCode.STOP_SCRIPT, cause.message(), null, cause);
	}

	private void addWarning(JsonPart part, CheckCode code, String message, @Nullable Integer position,
			@Nullable OpenPlaceCause cause) {
		if (isFullOfWarnings()) {
			return;
		}
		Finding warning = findingOf(part, code, message, position, null, cause);
		warnings.add(warning);
		pathCharactersOfTheWarnings += warning.path().length();
	}

	/**
	 * For a rule whose data can change after a save, for example an access level: its finding at a node without a
	 * change must not stop each later save of the workflow. Only a code of {@link #errorsAtEachNode} must stop it.
	 */
	void addByChange(JsonPart part, CheckCode code) {
		addErrorOrWarning(part, code, null);
	}

	void addByChange(JsonPart part, CheckCode code, int position) {
		addErrorOrWarning(part, code, position);
	}

	private void addErrorOrWarning(JsonPart part, CheckCode code, Integer position) {
		if (!errorsAtEachNode.contains(code) && isInUnchangedNode(part)) {
			addWarning(part, code, code.message(), position, null);
		}
		else {
			addError(part, code, code.message(), position, null);
		}
	}

	boolean isInUnchangedNode(JsonPart part) {
		JsonPart node = nodeOf(part);
		return unchangedByAlias.computeIfAbsent(node.step(), _ -> unchanged.test(node));
	}

	static JsonPart nodeOf(JsonPart part) {
		return part.path().get(STEPS_OF_A_NODE - 1);
	}

	CheckResult toResult(List<String> globalVariables) {
		List<Finding> warningsWithSpace = new ArrayList<>();
		int pathCharacters = pathCharactersOfTheErrors;
		for (Finding warning : warnings) {
			if (pathCharacters > MAX_PATH_CHARACTERS) {
				break;
			}
			warningsWithSpace.add(warning);
			pathCharacters += warning.path().length();
		}
		return new CheckResult(errors, warningsWithSpace, globalVariables);
	}

	private static Finding findingOf(JsonPart part, CheckCode code, String message, @Nullable Integer position,
			@Nullable Integer line, @Nullable OpenPlaceCause cause) {
		return new Finding(aliasOf(part), pointer(part.steps()), code, message, position, line, cause);
	}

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

	static String pointer(List<String> steps) {
		StringBuilder pointer = new StringBuilder();
		for (String step : steps) {
			pointer.append('/').append(step.replace("~", "~0").replace("/", "~1"));
		}
		return pointer.toString();
	}

	static List<String> stepsOf(String pointer) {
		return Stream.of(pointer.split("/", -1))
			.skip(1)
			.map(step -> step.replace("~1", "/").replace("~0", "~"))
			.toList();
	}

}
