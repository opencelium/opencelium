package io.opencelium.core.workflow.rules;

import io.opencelium.common.workflow.Alias;
import io.opencelium.execution.ocel.ExpressionReader;
import io.opencelium.execution.ocel.PatternBudget;
import io.opencelium.execution.ocel.PreparedPattern;

/**
 * The codes of the check of a workflow, each with 1 fixed message. For {@link #ABOVE_ADMIN_LIMIT}, the rule adds the
 * setting key and the limit to the fixed message. For {@link #SCRIPT_SYNTAX}, the cause of the script engine replaces the
 * fixed message. An HTTP client compares the code and never the message, so a code does not change. A fixed message holds
 * no value of the workflow, because a value of a node can be a credential.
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

	/** A setting of the workflow is above a limit that an installation admin can change. */
	ABOVE_ADMIN_LIMIT("above-admin-limit", "The value is above an admin limit."),

	/** The alias of a node does not have the form of an alias, or it is a reserved word. */
	INVALID_ALIAS("invalid-alias", "An alias has 1 to " + Alias.MAX_LENGTH + " characters: first a letter, and then"
			+ " letters, digits, _ and -. The words " + Alias.GLOBAL + ", " + Alias.WEBHOOK + " and " + Alias.RUN
			+ " are reserved."),

	/** The name of an input of a script does not have the form of an input name, or no variable can have it. */
	INVALID_INPUT_NAME("invalid-input-name", "The name of an input of a script has 1 to " + Alias.MAX_LENGTH
			+ " characters: first a letter, and then letters, digits and _. It is not a reserved word of the strict mode of"
			+ " JavaScript, for example class or let, and it is not eval, arguments or await."),

	/**
	 * A script has too many inputs or characters, or the scripts of the draft are too many or have too many characters
	 * together. Or the check of the code was above its limit of time or memory, or the code is too deep for the script
	 * engine.
	 */
	SCRIPT_OUTSIDE_LIMITS("script-outside-limits", "A script can have at most " + ScriptRules.MAX_INPUTS + " inputs, and"
			+ " at most " + ScriptCodeRules.MAX_CHARACTERS + " characters of code. A workflow can have at most "
			+ ScriptCodeRules.MAX_SCRIPTS + " scripts, with at most " + ScriptCodeRules.MAX_CHARACTERS_OF_A_DRAFT
			+ " characters of code together. The check of a code must not need too much time or memory, and the code must"
			+ " not have too many levels, for example of parentheses in each other. After a check above one of these limits,"
			+ " core examines no more codes."),

	/** The code of a script has a syntax error, or it closes its function, so the code after it is outside the script. */
	SCRIPT_SYNTAX("script-syntax", "The code of the script has a syntax error, or it is not the body of only 1 JavaScript"
			+ " function."),

	/** The installation has no script engine, as in the cloud mode, and the script is in a new or changed node. */
	SCRIPT_SERVICE_MISSING("script-service-missing", "This installation has no script service, so a new or changed node"
			+ " cannot have a script."),

	/**
	 * A script is at a place that permits none: in place of all path parameters, all query parameters or all headers of a
	 * request, in a header that carries a credential, or in an input of a script.
	 */
	SCRIPT_NOT_PERMITTED("script-not-permitted", "A script is not permitted at this place. The full path, query or"
			+ " header of a request cannot be a script. A value of the headers Authorization, Proxy-Authorization and Cookie,"
			+ " and an input of a script, cannot be or hold a script. A script can be the value of 1 path parameter, query"
			+ " parameter or other header, the full body or a value in the body, the full URL, the condition of an if or the"
			+ " items of a loop."),

	/** A key starts with {@code $oc_} and is not the key of an expression and not the key of a script. */
	UNKNOWN_MARKER("unknown-marker", "A key that starts with " + ExpressionRules.MARKER_START + " can only be "
			+ ExpressionRules.EXPRESSION + ", the key of an expression, or " + ScriptRules.SCRIPT
			+ ", the key of a script."),

	/** An expression is empty, or it does not follow the language of the expressions. */
	INVALID_EXPRESSION("invalid-expression", "The expression is empty, or it does not follow the language of the"
			+ " expressions. The field position gives the first incorrect character."),

	/** An expression has an unknown function, or a function with a wrong number of arguments. */
	EXPRESSION_FUNCTION("expression-function", "The expression has an unknown function, or a function with a wrong number"
			+ " of arguments. The field position gives the start of the function."),

	/** The value after {@code matches} is not 1 quoted text with a regular expression of the RE2 syntax. */
	EXPRESSION_PATTERN("expression-pattern", "The value after matches is not a correct pattern. A pattern is 1 quoted text"
			+ " with a regular expression of the RE2 syntax, which repeats a part at most 1000 times. The field"
			+ " position gives the start of the value."),

	/**
	 * An expression has too many characters, or too many parentheses, lists and functions in each other. Or a number in it
	 * has too many digits. Or a pattern in it has too many characters or is too large for the library, or the
	 * patterns of the workflow together have too many characters or a size that is too large.
	 */
	EXPRESSION_OUTSIDE_LIMITS("expression-outside-limits", "An expression can have at most "
			+ ExpressionReader.MAX_CHARACTERS + " characters, and at most " + ExpressionReader.MAX_NESTED_PARTS
			+ " parentheses, lists and functions in each other. A number in it can have at most "
			+ ExpressionReader.MAX_DIGITS + " digits, and at most " + ExpressionReader.MAX_EXPONENT_DIGITS
			+ " digits in its exponent. A pattern in it can have at most " + PreparedPattern.MAX_CHARACTERS
			+ " characters, and it must not be too large for the RE2 library. All patterns of the workflow together can"
			+ " have at most " + PatternBudget.MAX_CHARACTERS + " characters, and a size of at most " + PatternBudget.MAX_SIZE
			+ ". With each repetition written out, the size counts 1 for each character, for each character class and for"
			+ " each of the signs | * + ?, and 2 for each group. A Unicode class adds 50, and a range in a character class adds"
			+ " 1 for each 100 characters in it. The check reads no more expressions"
			+ " after one of these 2 limits."),

	/**
	 * A placeholder of an expression names no public item of the connector of its node, or the node has no connector. The
	 * cases have 1 message, so that it does not show that the invoker has a protected or a private item with this name.
	 */
	PLACEHOLDER_NOT_USABLE("placeholder-not-usable", "A placeholder in the expression names no public item of the"
			+ " connector of the node, or the node has no connector. Capital letters and small letters are different. The"
			+ " field position gives the start of the placeholder."),

	/** An expression is in place of all path parameters, all query parameters or all headers of a request. */
	EXPRESSION_NOT_PERMITTED("expression-not-permitted", "The full path, query or header of a request cannot be an"
			+ " expression. An expression can be the value of 1 path parameter, query parameter or header, the full body,"
			+ " or a value in the body."),

	/** A quoted text of an expression has the start of a reference, also in a pattern. */
	REFERENCE_IN_QUOTED_TEXT("reference-in-quoted-text", "A quoted text of the expression holds {#, the start of a"
			+ " reference. A quoted text is only a text, so a run replaces no reference in it."),

	/** The code of a script has the start of a reference. */
	REFERENCE_IN_CODE("reference-in-code", "The code of the script holds {#, the start of a reference. A run replaces no"
			+ " reference in the code. Only an input of the script can hold a reference."),

	/** In a connector operation, a text of an input of a script has a placeholder outside an expression. */
	PLACEHOLDER_IN_SCRIPT_INPUT("placeholder-in-script-input", "The input of the script holds a placeholder outside an"
			+ " expression. A run replaces no placeholder there. An expression can give the value of a public item, for"
			+ " example { \"" + ExpressionRules.EXPRESSION + "\": \"{url}\" }."),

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

	/**
	 * A reference has a wrong form, it reads the request, the response or {@code failed} of a node that sends no request, or
	 * it reads the result of a node that is no script.
	 */
	INVALID_REFERENCE("invalid-reference", "A reference in the text has a wrong form, or it reads the request, the"
			+ " response or failed of a script, an if, a loop or a parallel, or it reads the result of a node that is no"
			+ " script."),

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

	/** The {@code :name} parts of the URL and the names in {@code request.path} are different. */
	URL_PARAMETER_MISMATCH("url-parameter-mismatch", "The :name parts in the path of the URL and the names in"
			+ " request.path must be the same. A URL that is a script has no :name part."),

	/** The name of a query parameter holds a reference, in the URL or in {@code request.query}. */
	QUERY_NAME_REFERENCE("query-name-reference", "The name of a query parameter cannot hold a reference. Only its value"
			+ " can."),

	/** The name of a query parameter occurs 2 times: in the URL, or in the URL and in {@code request.query}. */
	QUERY_NAME_REPEATED("query-name-repeated", "The name of a query parameter can occur only 1 time in the URL and in"
			+ " request.query together."),

	/** The URL or a header that carries a credential has a credential that is in the workflow as a readable text. */
	CLEAR_TEXT_CREDENTIAL("clear-text-credential", "A username or a password in the URL, and each value of the headers"
			+ " Authorization, Proxy-Authorization and Cookie, must have a reference. In an operation node, it can have a"
			+ " placeholder. In an expression, a reference or a placeholder in a quoted text does not count."),

	/**
	 * The OpenCelium user cannot use the connector of the node. The 2 cases have 1 message, so that it does not show
	 * that the connector exists.
	 */
	CONNECTOR_NOT_USABLE("connector-not-usable", "No connector has this key, or the OpenCelium user does not have the"
			+ " access level execute on the connector."),

	/**
	 * The OpenCelium user cannot use a global variable that a reference names. The 2 cases have 1 message, so that it does
	 * not show that the global variable exists. The rules give no other code for such a reference, so that no code shows
	 * that the global variable is secret.
	 */
	GLOBAL_VARIABLE_NOT_USABLE("global-variable-not-usable", "A reference in the text names a global variable that does"
			+ " not exist, or the OpenCelium user does not have the access level execute on it. Capital letters and small"
			+ " letters are different."),

	/**
	 * The workflow limit of a global variable that a reference names does not have the workflow. Only an OpenCelium user who
	 * can use the global variable gets this code. A new workflow has no workflow key yet, so it is in no workflow limit.
	 */
	GLOBAL_VARIABLE_OUTSIDE_LIMIT("global-variable-outside-limit", "A reference in the text names a global variable that"
			+ " only some workflows can use, and this workflow is not one of them. A new workflow is never one of them."),

	/** The path of a reference finds nothing in the value of the global variable. */
	GLOBAL_VARIABLE_PATH_EMPTY("global-variable-path-empty", "The path of a reference in the text finds nothing in the"
			+ " value of the global variable."),

	/**
	 * A reference names a secret global variable, and the text is in no header of a raw request, or it is in an input of a
	 * script.
	 */
	SECRET_NOT_IN_HEADER("secret-not-in-header", "A secret global variable is not permitted at this place. Only a value"
			+ " in request.header of a request node can hold it, and an input of a script cannot hold it."),

	/**
	 * A header of a raw request names a secret global variable, and the secret cannot go to the address of the node. A URL
	 * that is a script has no address before a run.
	 */
	SECRET_ADDRESS_REFUSED("secret-address-refused", "A secret global variable is not permitted for the address of this"
			+ " node. A URL that is a script has no address before a run."),

	/** A reference reads the headers of the request of a node that has a secret global variable in a header. */
	SECRET_READ_BY_REFERENCE("secret-read-by-reference", "A reference in the text reads the headers of the request of a"
			+ " node that has a secret global variable in a header. No reference can read these headers."),

	/** A header that carries a credential names a global variable that is not secret. */
	CREDENTIAL_NOT_SECRET("credential-not-secret", "A reference in a header Authorization, Proxy-Authorization or"
			+ " Cookie names a global variable that is not secret. Each OpenCelium user with access to that global variable"
			+ " can read its value."),

	/** The field {@code contentType} and the header {@code Content-Type} of a node give different formats of the body. */
	CONTENT_TYPE_MISMATCH("content-type-mismatch", "The header Content-Type and the field contentType of the node give"
			+ " different formats. The field gives the format of the body, and the header does not change."),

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
