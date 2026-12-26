package io.opencelium.core.workflow.rules;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/**
 * Collects the errors and the warnings of 1 workflow, {@value #MAX_FINDINGS} or less of each, and ignores each one
 * after that. It gives each of them the alias of its node and the JSON Pointer (RFC 6901) of its part.
 * <p>
 * A body can have a few long keys around many small errors, and each JSON Pointer repeats these keys. So the result
 * takes no more errors and warnings when their JSON Pointers have more than {@value #MAX_PATH_CHARACTERS} characters
 * together. Without this limit, a body of a few MB could give a response of 1 GB. The errors come first, because only
 * an error refuses a workflow: a warning never takes the space of an error. The collection itself has the same limit, 1
 * time for the errors and 1 time for the warnings, and it builds no JSON Pointer after it. So the memory for a large
 * body has a limit too.
 * <p>
 * Some rules depend on data that can change after a save, for example on an access level. They must not stop each later
 * save of a stored workflow, so {@code addByChange} makes their finding a warning at a node without a change. The rules
 * of the workflow can name codes that are an error also at such a node. A setting is no part of a node, so the rules of
 * the admin limits compare it with the stored one and add the error or the warning.
 */
final class Findings {

	static final int MAX_FINDINGS = 100;

	static final int MAX_PATH_CHARACTERS = 1_000_000;

	/** The number of steps from the body to a node or to an entry of the order: the draft, its field, and 1 more. */
	private static final int STEPS_OF_A_NODE = 3;

	private final List<Finding> errors = new ArrayList<>();

	private final List<Finding> warnings = new ArrayList<>();

	private int pathCharactersOfTheErrors;

	private int pathCharactersOfTheWarnings;

	private final Predicate<JsonPart> unchanged;

	private final Set<CheckCode> errorsAtEachNode;

	private final boolean takesErrors;

	/**
	 * The answers of {@link #unchanged} by alias. The answer reads the full node, and each text of a node can have a
	 * finding.
	 */
	private final Map<Object, Boolean> unchangedByAlias = new HashMap<>();

	/**
	 * @param unchanged        tells if a node of the workflow has no change; called 1 time or less for each node
	 * @param errorsAtEachNode the codes that {@code addByChange} adds as an error also at a node without a change; empty
	 *                         when there is none
	 */
	Findings(Predicate<JsonPart> unchanged, Set<CheckCode> errorsAtEachNode) {
		this(unchanged, errorsAtEachNode, true);
	}

	private Findings(Predicate<JsonPart> unchanged, Set<CheckCode> errorsAtEachNode, boolean takesErrors) {
		this.unchanged = unchanged;
		this.errorsAtEachNode = Set.copyOf(errorsAtEachNode);
		this.takesErrors = takesErrors;
	}

	/**
	 * The findings of a stored workflow, whose nodes have no change. They take only warnings and are always full for an
	 * error, so no rule needs time to look for one.
	 */
	static Findings ofAStoredWorkflow() {
		return new Findings(_ -> true, Set.of(), false);
	}

	/** Adds an error, which refuses the workflow. */
	void add(JsonPart part, CheckCode code) {
		addError(part, code, code.message(), null, null);
	}

	/**
	 * Adds an error, which refuses the workflow.
	 *
	 * @param message the message in place of the fixed one of the code, without a value of the workflow
	 */
	void add(JsonPart part, CheckCode code, String message) {
		addError(part, code, message, null, null);
	}

	/**
	 * Adds an error of an expression, which refuses the workflow.
	 *
	 * @param part     the text of the expression
	 * @param position the index of the incorrect character in the text, from 0
	 */
	void add(JsonPart part, CheckCode code, int position) {
		addError(part, code, code.message(), position, null);
	}

	/**
	 * Adds a syntax error in the code of a script, which refuses the workflow.
	 *
	 * @param code    the code of the script
	 * @param message the cause as the script engine gives it, which can repeat a word of the code, or the fixed message
	 * @param line    the number of the line in the code, from 1; {@code null} when the script engine gives none
	 */
	void addSyntaxError(JsonPart code, String message, Integer line) {
		addError(code, CheckCode.SCRIPT_SYNTAX, message, null, line);
	}

	private void addError(JsonPart part, CheckCode code, String message, Integer position, Integer line) {
		if (isFull()) {
			return;
		}
		Finding error = findingOf(part, code, message, position, line);
		errors.add(error);
		pathCharactersOfTheErrors += error.path().length();
	}

	/** @return {@code true} when the result takes no more errors, so that a rule has no reason to look for more */
	boolean isFull() {
		return !takesErrors || errors.size() >= MAX_FINDINGS || pathCharactersOfTheErrors > MAX_PATH_CHARACTERS;
	}

	/**
	 * Adds a warning, which does not refuse the workflow. After the limit of the warnings alone, the result has no space
	 * for 1 more in any case, because it counts the errors too.
	 */
	void addWarning(JsonPart part, CheckCode code) {
		addWarning(part, code, code.message(), null);
	}

	/**
	 * Adds a warning, which does not refuse the workflow.
	 *
	 * @param message the message in place of the fixed one of the code, without a value of the workflow
	 */
	void addWarning(JsonPart part, CheckCode code, String message) {
		addWarning(part, code, message, null);
	}

	private void addWarning(JsonPart part, CheckCode code, String message, Integer position) {
		if (warnings.size() >= MAX_FINDINGS || pathCharactersOfTheWarnings > MAX_PATH_CHARACTERS) {
			return;
		}
		Finding warning = findingOf(part, code, message, position, null);
		warnings.add(warning);
		pathCharactersOfTheWarnings += warning.path().length();
	}

	/**
	 * Adds an error at a new node and at a changed node, and a warning at a node without a change. A code that is an error
	 * at each node gives an error there too.
	 *
	 * @param part a part of a node
	 */
	void addByChange(JsonPart part, CheckCode code) {
		addErrorOrWarning(part, code, null);
	}

	/**
	 * Adds an error or a warning of an expression, by the same rule as {@link #addByChange(JsonPart, CheckCode)}.
	 *
	 * @param part     the text of the expression, in a node
	 * @param position the index of the start of the incorrect part in the text, from 0
	 */
	void addByChange(JsonPart part, CheckCode code, int position) {
		addErrorOrWarning(part, code, position);
	}

	private void addErrorOrWarning(JsonPart part, CheckCode code, Integer position) {
		if (!errorsAtEachNode.contains(code) && isInUnchangedNode(part)) {
			addWarning(part, code, code.message(), position);
		}
		else {
			addError(part, code, code.message(), position, null);
		}
	}

	/**
	 * @param part a part of a node, or the node itself
	 * @return {@code true} when the node has no change
	 */
	boolean isInUnchangedNode(JsonPart part) {
		JsonPart node = nodeOf(part);
		return unchangedByAlias.computeIfAbsent(node.step(), _ -> unchanged.test(node));
	}

	/**
	 * @param part a part of a node, or the node itself
	 * @return the node
	 */
	static JsonPart nodeOf(JsonPart part) {
		return part.path().get(STEPS_OF_A_NODE - 1);
	}

	/**
	 * @param globalVariables the names of the global variables that the nodes name
	 * @return the names, and the errors and the warnings, each in the order in which the rules found them
	 */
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

	private static Finding findingOf(JsonPart part, CheckCode code, String message, Integer position, Integer line) {
		return new Finding(aliasOf(part), pointer(part.steps()), code, message, position, line);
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
	static String pointer(List<String> steps) {
		StringBuilder pointer = new StringBuilder();
		for (String step : steps) {
			pointer.append('/').append(step.replace("~", "~0").replace("/", "~1"));
		}
		return pointer.toString();
	}

}
