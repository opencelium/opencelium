package io.opencelium.core.workflow.rules;

import org.jspecify.annotations.Nullable;

import io.opencelium.common.workflow.Alias;
import io.opencelium.core.workflow.OpenPlace;
import io.opencelium.core.workflow.shared.WorkflowError;
import io.opencelium.execution.ocel.ExpressionReader;
import io.opencelium.execution.ocel.PatternBudget;
import io.opencelium.execution.ocel.PreparedPattern;

/** An HTTP client compares the code, so a code must not change. */
public enum CheckCode {

	UNKNOWN_FIELD("unknown-field", "The object has no field with this name."),

	MISSING_FIELD("missing-field", "A necessary field is missing."),

	WRONG_TYPE("wrong-type", "The JSON type of the value is not the type of the field."),

	OUTSIDE_LIMITS("outside-limits", "The value is outside a limit: its length, its number, its count, the digits or"
			+ " the exponent of a number, the levels of the draft, or the filter conditions of all references"
			+ " together."),

	CONTROL_CHARACTER("control-character", "The text or the key has a control character that it must not have."),

	INVALID_VALUE("invalid-value", "The value is not one of the values of the field, or it does not have the form of"
			+ " the field, or the text or the key has half of a surrogate pair."),

	ABOVE_ADMIN_LIMIT("above-admin-limit", "The value is above an admin limit."),

	INVALID_ALIAS("invalid-alias", "An alias has 1 to " + Alias.MAX_LENGTH + " characters: first a letter, and then"
			+ " letters, digits, _ and -. The words " + Alias.GLOBAL + ", " + Alias.WEBHOOK + " and " + Alias.RUN
			+ " are reserved."),

	INVALID_INPUT_NAME("invalid-input-name", "The name of an input of a script has 1 to " + Alias.MAX_LENGTH
			+ " characters: first a letter, and then letters, digits and _. It is not a reserved word of the strict mode of"
			+ " JavaScript, for example class or let, and it is not eval, arguments or await."),

	SCRIPT_OUTSIDE_LIMITS("script-outside-limits", "A script can have at most " + ScriptRules.MAX_INPUTS + " inputs, and"
			+ " at most " + ScriptCodeRules.MAX_CHARACTERS + " characters of code. A workflow can have at most "
			+ ScriptCodeRules.MAX_SCRIPTS + " scripts, with at most " + ScriptCodeRules.MAX_CHARACTERS_OF_A_DRAFT
			+ " characters of code together. The check of a code must not need too much time or memory, and the code must"
			+ " not have too many levels, for example of parentheses in each other. After a check above one of these limits,"
			+ " core examines no more codes."),

	SCRIPT_SYNTAX("script-syntax", "The code of the script has a syntax error, or it is not the body of only 1 JavaScript"
			+ " function."),

	SCRIPT_SERVICE_MISSING("script-service-missing", "This installation has no script service, so a new or changed node"
			+ " cannot have a script."),

	SCRIPT_NOT_PERMITTED("script-not-permitted", "A script is not permitted at this place. The full path, query or"
			+ " header of a request cannot be a script. A value of the headers Authorization, Proxy-Authorization and Cookie,"
			+ " and an input of a script, cannot be or hold a script. A script can be the value of 1 path parameter, query"
			+ " parameter or other header, the full body or a value in the body, the full URL, the condition of an if or the"
			+ " items of a loop."),

	UNKNOWN_MARKER("unknown-marker", "A key that starts with " + ExpressionRules.MARKER_START + " can only be "
			+ ExpressionRules.EXPRESSION + ", the key of an expression, or " + ScriptRules.SCRIPT
			+ ", the key of a script."),

	INVALID_EXPRESSION("invalid-expression", "The expression is empty, or it does not follow the language of the"
			+ " expressions. The field position gives the first incorrect character."),

	EXPRESSION_FUNCTION("expression-function", "The expression has an unknown function, or a function with a wrong number"
			+ " of arguments. The field position gives the start of the function."),

	EXPRESSION_PATTERN("expression-pattern", "The value after matches is not a correct pattern. A pattern is 1 quoted text"
			+ " with a regular expression of the RE2 syntax, which repeats a part at most 1000 times. The field"
			+ " position gives the start of the value."),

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

	/** 1 message for all cases: it must not show that the invoker has a protected or a private item with this name. */
	PLACEHOLDER_NOT_USABLE("placeholder-not-usable", "A placeholder in the expression names no public item of the"
			+ " connector of the node, or the node has no connector. Capital letters and small letters are different. The"
			+ " field position gives the start of the placeholder."),

	EXPRESSION_NOT_PERMITTED("expression-not-permitted", "The full path, query or header of a request cannot be an"
			+ " expression. An expression can be the value of 1 path parameter, query parameter or header, the full body,"
			+ " or a value in the body."),

	REFERENCE_IN_QUOTED_TEXT("reference-in-quoted-text", "A quoted text of the expression holds {#, the start of a"
			+ " reference. A quoted text is only a text, so a run replaces no reference in it."),

	REFERENCE_IN_CODE("reference-in-code", "The code of the script holds {#, the start of a reference. A run replaces no"
			+ " reference in the code. Only an input of the script can hold a reference."),

	PLACEHOLDER_IN_SCRIPT_INPUT("placeholder-in-script-input", "The input of the script holds a placeholder outside an"
			+ " expression. A run replaces no placeholder there. An expression can give the value of a public item, for"
			+ " example { \"" + ExpressionRules.EXPRESSION + "\": \"{url}\" }."),

	NODE_NOT_IN_ORDER("node-not-in-order", "The order has no entry for the node."),

	ALIAS_REPEATED("alias-repeated", "The order can name a node only 1 time, and an entry before this one names the"
			+ " same node."),

	ALIAS_UNKNOWN("alias-unknown", "The workflow has no node with this alias."),

	ORDER_TOO_DEEP("order-too-deep", "The order can have at most " + OrderRules.MAX_LEVELS + " levels, and the entries"
			+ " in this list are below the last one."),

	INVALID_REFERENCE("invalid-reference", "A reference in the text has a wrong form, or it reads the request, the"
			+ " response or failed of a script, an if, a loop or a parallel, or it reads the result of a node that is no"
			+ " script."),

	REFERENCE_UNKNOWN_NODE("reference-unknown-node", "A reference in the text names an alias that no node of the"
			+ " workflow has."),

	REFERENCE_NOT_BEFORE("reference-not-before", "A reference in the text reads a node that is not before this node in"
			+ " the order, or that is in another branch of the same if or parallel."),

	REFERENCE_OUTSIDE_LOOP("reference-outside-loop", "A reference in the text reads the element or the number of a round,"
			+ " and this node is not in that loop."),

	ROUND_SELECTOR_COUNT("round-selector-count", "A reference in the text must have exactly 1 round selector for each"
			+ " loop that is around the node of the reference and not around this node. For a node with the field"
			+ " split, 1 request selector, for example [*] or [0], comes after them; only failed can be without it."),

	URL_PARAMETER_MISMATCH("url-parameter-mismatch", "The :name parts in the path of the URL and the names in"
			+ " request.path must be the same. A URL that is a script has no :name part."),

	QUERY_NAME_REFERENCE("query-name-reference", "The name of a query parameter cannot hold a reference. Only its value"
			+ " can."),

	QUERY_NAME_REPEATED("query-name-repeated", "The name of a query parameter can occur only 1 time in the URL and in"
			+ " request.query together."),

	CLEAR_TEXT_CREDENTIAL("clear-text-credential", "A username or a password in the URL, and each value of the headers"
			+ " Authorization, Proxy-Authorization and Cookie, must have a reference. In an operation node, it can have a"
			+ " placeholder. In an expression, a reference or a placeholder in a quoted text does not count."),

	/** 1 message for the 2 cases: it must not show that the connector exists. */
	CONNECTOR_NOT_USABLE("connector-not-usable", "No connector has this key, or the OpenCelium user does not have the"
			+ " access level execute on the connector."),

	/** 1 message for the 2 cases: it must not show that the global variable exists. */
	GLOBAL_VARIABLE_NOT_USABLE("global-variable-not-usable", "A reference in the text names a global variable that does"
			+ " not exist, or the OpenCelium user does not have the access level execute on it. Capital letters and small"
			+ " letters are different."),

	GLOBAL_VARIABLE_OUTSIDE_LIMIT("global-variable-outside-limit", "A reference in the text names a global variable that"
			+ " only some workflows can use, and this workflow is not one of them. A new workflow is never one of them."),

	GLOBAL_VARIABLE_PATH_EMPTY("global-variable-path-empty", "The path of a reference in the text finds nothing in the"
			+ " value of the global variable."),

	SECRET_NOT_IN_HEADER("secret-not-in-header", "A secret global variable is not permitted at this place. Only a value"
			+ " in request.header of a request node can hold it, and an input of a script cannot hold it."),

	SECRET_ADDRESS_REFUSED("secret-address-refused", "A secret global variable is not permitted for the address of this"
			+ " node. A URL that is a script has no address before a run."),

	SECRET_READ_BY_REFERENCE("secret-read-by-reference", "A reference in the text reads the headers of the request of a"
			+ " node that has a secret global variable in a header. No reference can read these headers."),

	CREDENTIAL_NOT_SECRET("credential-not-secret", "A reference in a header Authorization, Proxy-Authorization or"
			+ " Cookie names a global variable that is not secret. Each OpenCelium user with access to that global variable"
			+ " can read its value."),

	CONTENT_TYPE_MISMATCH("content-type-mismatch", "The header Content-Type and the field contentType of the node give"
			+ " different formats. The field gives the format of the body, and the header does not change."),

	RETRY_NOT_SAFE("retry-not-safe", "The node can send a failed request again, and its method is POST or PATCH. The"
			+ " external system can then do the work of the request 2 times, for example after a timeout."),

	SPLIT_LIST_PLACE("split-list-place", "The list of split names no place in the body of the node, or a place inside a"
			+ " value that only a run gives, for example the result of an expression."),

	SPLIT_BODY_FORMAT("split-body-format", "A node with split needs a body in JSON, and the field contentType or the"
			+ " header Content-Type gives another format."),

	SPLIT_ELEMENT_FORM("split-element-form", "The list of split names an array in the body with no entry or with more"
			+ " than 1. An array with 1 entry describes each element of the list. A reference, an expression or a script at"
			+ " the list gives the full list."),

	SPLIT_SOURCE_LIST("split-source-list", "The description of 1 element at the list of split needs references to exactly"
			+ " 1 source list: the list at the first [*], filter or slice of a reference. Its references name no source"
			+ " list, or they name different ones."),

	BLOCK_EMPTY("block-empty", "The if, the loop or the branch of the parallel holds no node."),

	INVALID_PLACE_NAME("invalid-place-name", "The name of a place has 1 to " + Alias.MAX_LENGTH + " characters: first"
			+ " a letter, and then letters, digits, _ and -."),

	PLACE_REPEATED("place-repeated", "A connector before this one has the same name of a place."),

	UNKNOWN_CONNECTOR("unknown-connector", "No node of the workflow has a connector with this key."),

	UNKNOWN_PLACE("unknown-place", "The workflow template has no place with this name."),

	PLACE_WITHOUT_CONNECTOR("place-without-connector", "The body gives no connector for this place."),

	PLACE_WITHOUT_NODE("place-without-node", "No node of the draft names this place."),

	POSSIBLE_CREDENTIAL(WorkflowError.POSSIBLE_CREDENTIAL.code(), "The name of the field, of the input of a script, or of"
			+ " a parameter in the query of the URL, is a name of a credential, and its value is typed or holds a typed"
			+ " value. A template file can go to other persons. A reference to a global variable keeps the value out of it."
			+ " Only a header of a request node can refer to a secret global variable. Each OpenCelium user with access to"
			+ " another global variable can read its value."),

	/** Each warning with this code has the message of its cause. */
	STOP_SCRIPT(OpenPlace.CODE),

	PART_REMOVED("part-removed", "The conversion of the old template file removed this part, because a workflow has no"
			+ " equal part.");

	private final String code;

	private final @Nullable String message;

	CheckCode(String code) {
		this(code, null);
	}

	CheckCode(String code, @Nullable String message) {
		this.code = code;
		this.message = message;
	}

	public String code() {
		return code;
	}

	public @Nullable String message() {
		return message;
	}

}
