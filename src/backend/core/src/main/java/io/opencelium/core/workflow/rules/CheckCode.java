package io.opencelium.core.workflow.rules;

import io.opencelium.common.workflow.Alias;

/**
 * The codes of the check of a workflow, each with 1 fixed message. An HTTP client compares the code and never the
 * message, so a code does not change. A message holds no value of a node, because a value can be a credential.
 */
public enum CheckCode {

	/** The object has no field with this name. */
	UNKNOWN_FIELD("unknown-field", "The object has no field with this name."),

	/** A necessary field is not in its object. A field with {@code null} is in its object, with a wrong type. */
	MISSING_FIELD("missing-field", "A necessary field is missing."),

	/** The JSON type of the value is not the type of the field. */
	WRONG_TYPE("wrong-type", "The JSON type of the value is not the type of the field."),

	/**
	 * The value is outside a limit: a length, a number, a count, the digits or the exponent of a number, the levels of the
	 * draft, or the filter conditions of all references together.
	 */
	OUTSIDE_LIMITS("outside-limits", "The value is outside a limit: its length, its number, its count, the digits or"
			+ " the exponent of a number, the levels of the draft, or the filter conditions of all references"
			+ " together."),

	/** A text or a key has a control character that it must not have. */
	CONTROL_CHARACTER("control-character", "The text or the key has a control character that it must not have."),

	/**
	 * The value is not one of the values, or does not have the form, that the field permits. Also a text or a key with
	 * half of a surrogate pair, which the database does not keep as it is.
	 */
	INVALID_VALUE("invalid-value", "The value is not one of the values of the field, or it does not have the form of"
			+ " the field, or the text or the key has half of a surrogate pair."),

	/** The alias of a node does not have the form of an alias, or it is a reserved word. */
	INVALID_ALIAS("invalid-alias", "An alias has 1 to " + Alias.MAX_LENGTH + " characters: first a letter, and then"
			+ " letters, digits, _ and -. The words " + Alias.GLOBAL + " and " + Alias.WEBHOOK + " are reserved."),

	/** A key starts with {@code $oc_} and is not the key of an expression. */
	UNKNOWN_MARKER("unknown-marker", "A key that starts with " + ExpressionRules.MARKER_START + " can only be "
			+ ExpressionRules.EXPRESSION + ", the key of an expression."),

	/** No entry of the order names the node. */
	NODE_NOT_IN_ORDER("node-not-in-order", "The order has no entry for the node."),

	/** An entry before this one names the same node. */
	ALIAS_REPEATED("alias-repeated", "The order can name a node only 1 time, and an entry before this one names the"
			+ " same node."),

	/** The entry names no node of the workflow. Capital letters and small letters are different. */
	ALIAS_UNKNOWN("alias-unknown", "The workflow has no node with this alias."),

	/** The list holds entries below the last level of the order. */
	ORDER_TOO_DEEP("order-too-deep", "The order can have at most " + OrderRules.MAX_LEVELS + " levels, and the entries"
			+ " in this list are below the last one."),

	/** A reference has a wrong form, or it reads the request or the response of a node that sends no request. */
	INVALID_REFERENCE("invalid-reference", "A reference in the text has a wrong form, or it reads the request or the"
			+ " response of an if, a loop or a parallel."),

	/** The workflow has no node with the alias in a reference. Capital letters and small letters are different. */
	REFERENCE_UNKNOWN_NODE("reference-unknown-node", "A reference in the text names an alias that no node of the"
			+ " workflow has."),

	/** A reference reads a node that is not before its reader in the order, or that is in another branch. */
	REFERENCE_NOT_BEFORE("reference-not-before", "A reference in the text reads a node that is not before this node in"
			+ " the order, or that is in another branch of the same if or parallel."),

	/** A reference reads the element or the number of a round, and its reader is not in that LOOP. */
	REFERENCE_OUTSIDE_LOOP("reference-outside-loop", "A reference in the text reads the element or the number of a round,"
			+ " and this node is not in that loop."),

	/** A reference has not exactly 1 round selector for each LOOP that is around its node and not around its reader. */
	ROUND_SELECTOR_COUNT("round-selector-count", "A reference in the text must have exactly 1 round selector for each"
			+ " loop that is around the node of the reference and not around this node."),

	/** An IF, a LOOP or a branch of a Parallel holds no node. */
	BLOCK_EMPTY("block-empty", "The if, the loop or the branch of the parallel holds no node.");

	private final String code;

	private final String message;

	CheckCode(String code, String message) {
		this.code = code;
		this.message = message;
	}

	/** @return the code of the response: a fixed text, never the name of the constant */
	public String code() {
		return code;
	}

	/** @return the fixed message of the code */
	public String message() {
		return message;
	}

}
