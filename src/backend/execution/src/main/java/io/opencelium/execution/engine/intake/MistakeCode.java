package io.opencelium.execution.engine.intake;

import io.opencelium.execution.node.NodeErrorCode;
import io.opencelium.execution.ocel.ExpressionError;
import io.opencelium.execution.reference.ReaderError;

/**
 * The code and the message of each mistake that the engine finds in a workflow outside the fields of a request. A mistake
 * in an expression, in a reference or in the code of a script has the code that a save of the workflow gives it, so an
 * OpenCelium user sees 1 code for 1 mistake. An HTTP client compares the code, so it does not change. A message shows no
 * value of the workflow and no word of a code.
 */
enum MistakeCode {

	/** This version of the engine executes no LOOP. */
	LOOP_NOT_SUPPORTED("loop-not-supported", "The engine cannot execute a loop. Remove the loop from the workflow."),

	/**
	 * This version of the engine runs no script as a condition or as the items of a LOOP, and it runs another script only
	 * with a script engine. The error is for the full run, so its message is correct in both cases.
	 */
	SCRIPT_NOT_SUPPORTED("script-not-supported", "The engine cannot run a script of the workflow. It runs no script as the"
			+ " condition of an if or as the items of a loop, which is an object with the key $oc_script. It runs a script"
			+ " node and a script in a request only when the installation has a script engine. Remove each script that the"
			+ " engine cannot run from the workflow."),

	/** An input of a script reads a secret global variable. The result of the script could show the secret at any place. */
	SECRET_IN_SCRIPT(NodeErrorCode.SECRET_PLACE.text(), "An input of a script has a reference to a secret global variable."
			+ " No script can read a secret, also not a script in a header. Remove the reference from the input in the"
			+ " workflow, or set it directly in a header of a request node."),

	/** An input of a script has a fixed number that is too large for a script. */
	NUMBER_IN_SCRIPT(NodeErrorCode.INCORRECT_VALUE.text(), "An input of a script has a number with more than 1,000 digits,"
			+ " also when the workflow has it with an exponent. A script gets a large number as a text with all of its"
			+ " digits. Set another number in the workflow."),

	/** The Java of the engine does not know the time zone of a workflow with a script. */
	UNKNOWN_TIME_ZONE(NodeErrorCode.INCORRECT_VALUE.text(), "The engine does not know the time zone of the workflow, and a"
			+ " script needs it for its dates. The Java of the engine can have fewer time zones than the Java of core. Choose"
			+ " another time zone in the settings of the workflow. If the workflow has no time zone of its own, ask an admin"
			+ " for another value of the setting workflows.time-zone."),

	/** The code of a script has a syntax error, or it closes its function. */
	SCRIPT_SYNTAX("script-syntax", "The code of the script has a syntax error, or it is not the body of only 1 JavaScript"
			+ " function. The field line gives the line in the code, when the script engine knows it. Correct the code in"
			+ " the workflow."),

	/** The examination of the code of a script is above a limit of the run. */
	SCRIPT_OUTSIDE_LIMITS("script-outside-limits", "The examination of the code of the script needs too much time or"
			+ " memory, or the code has too many levels, for example of parentheses in each other. The engine examined no"
			+ " more codes after this one. Use a smaller code in the workflow, or higher values for the settings"
			+ " runs.max-script-seconds and runs.max-script-memory-mb. All scripts together have an eighth of the memory of"
			+ " the process, so a process with little memory needs more memory too."),

	/** An expression is empty, or it does not follow the language of the expressions. */
	INVALID_EXPRESSION("invalid-expression", "The expression is empty, or it does not follow the language of the"
			+ " expressions. The field position gives the first incorrect character. Correct the expression in the"
			+ " workflow."),

	/** An expression has an unknown function, or a function with a wrong number of arguments. */
	EXPRESSION_FUNCTION("expression-function", "The expression has an unknown function, or a function with a wrong number"
			+ " of arguments. The field position gives the start of the function. Correct the function in the workflow."),

	/** The value after {@code matches} is no correct pattern. */
	EXPRESSION_PATTERN("expression-pattern", "The value after matches is not a correct pattern. The field position gives"
			+ " the start of the value. Set 1 quoted text with a regular expression of the RE2 syntax in the workflow."),

	/** An expression is too long, or a part of it is above a limit. */
	EXPRESSION_OUTSIDE_LIMITS("expression-outside-limits", "The expression is too long, or it has a part above a limit:"
			+ " a number, a pattern, or the parentheses, lists and functions in each other. The field position gives the"
			+ " start of this part. Use a smaller expression in the workflow."),

	/** A reference has a wrong form, or it reads data that its node does not have. */
	INVALID_REFERENCE("invalid-reference", "A reference in the text has a wrong form, or it reads the request or the"
			+ " response of a script, an if, a loop or a parallel, or it reads the result of a node that is no script."
			+ " Correct the reference in the workflow."),

	/** The workflow has no node with the alias of a reference. */
	REFERENCE_UNKNOWN_NODE("reference-unknown-node", "A reference in the text names an alias that no node of the workflow"
			+ " has. Use the alias of a node before this one."),

	/** A reference reads a node that is not before its reader in the order, or that is in another branch. */
	REFERENCE_NOT_BEFORE("reference-not-before", "A reference in the text reads a node that is not before this node in the"
			+ " order, or that is in another branch of the same if or parallel. Use a node before this one, or move the"
			+ " node in the workflow."),

	/** A reference reads the element or the number of a round, and its reader is not in that LOOP. */
	REFERENCE_OUTSIDE_LOOP("reference-outside-loop", "A reference in the text reads the element or the number of a round,"
			+ " and this node is not in that loop. Use another reference, or move the node into the loop."),

	/** A reference has not exactly 1 round selector for each LOOP that is around its node and not around its reader. */
	ROUND_SELECTOR_COUNT("round-selector-count", "A reference in the text must have exactly 1 round selector for each loop"
			+ " that is around the node of the reference and not around this node. Correct the reference in the workflow.");

	private final String text;

	private final String message;

	MistakeCode(String text, String message) {
		this.text = text;
		this.message = message;
	}

	static MistakeCode of(ExpressionError error) {
		return switch (error) {
			case SYNTAX -> INVALID_EXPRESSION;
			case FUNCTION -> EXPRESSION_FUNCTION;
			case PATTERN -> EXPRESSION_PATTERN;
			case OUTSIDE_LIMITS -> EXPRESSION_OUTSIDE_LIMITS;
		};
	}

	static MistakeCode of(ReaderError error) {
		return switch (error) {
			case UNKNOWN_NODE -> REFERENCE_UNKNOWN_NODE;
			case NO_REQUEST, NO_RESULT -> INVALID_REFERENCE;
			case NOT_BEFORE -> REFERENCE_NOT_BEFORE;
			case OUTSIDE_LOOP -> REFERENCE_OUTSIDE_LOOP;
			case ROUND_SELECTOR_COUNT -> MistakeCode.ROUND_SELECTOR_COUNT;
		};
	}

	/** @return the code of the error: a fixed text, never the name of the constant */
	String text() {
		return text;
	}

	/** @return the cause and the repair, for the OpenCelium user */
	String message() {
		return message;
	}

}
