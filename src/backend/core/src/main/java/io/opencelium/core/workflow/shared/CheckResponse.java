package io.opencelium.core.workflow.shared;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * The JSON form of the errors and the warnings of a workflow: the body of a check, and the 2 more fields of the error
 * {@code invalid-workflow}.
 *
 * @param errors   the errors of the workflow
 * @param warnings the warnings of the workflow
 */
@Schema(name = "WorkflowCheckResult", description = "The errors and the warnings of a workflow.")
public record CheckResponse(
		@Schema(description = "The errors of the workflow, 100 or less. Core refuses a save of a workflow with an"
				+ " error.") List<Entry> errors,
		@Schema(description = "The warnings of the workflow, 100 or less. A warning does not refuse a save.")
		List<Entry> warnings) {

	public CheckResponse {
		errors = List.copyOf(errors);
		warnings = List.copyOf(warnings);
	}

	/** Only the number of entries: Spring writes the body of a response to the log at the level DEBUG. */
	@Override
	public String toString() {
		return "CheckResponse[errors=" + errors.size() + ", warnings=" + warnings.size() + "]";
	}

	/**
	 * The JSON form of 1 error or 1 warning. It holds no value of the workflow. The 1 exception is the message of a syntax
	 * error, which can repeat a word of the code of the script.
	 *
	 * @param alias    the alias of the node with the part, or of the node that the entry with the part names; not in the
	 *                 JSON form for each other part
	 * @param path     the JSON Pointer of the incorrect part
	 * @param code     the code
	 * @param message  the fixed message of the code; for a setting above an admin limit, also with the setting key and the
	 *                 limit; for a syntax error in the code of a script, the cause as the script engine gives it
	 * @param position the index of the first incorrect character of an expression, or of the start of its first incorrect
	 *                 placeholder; not in the JSON form for each other part
	 * @param line     the number of the line with the syntax error in the code of a script, from 1; not in the JSON form for
	 *                 each other part, and when the script engine gives none
	 */
	@Schema(name = "WorkflowFinding", description = "1 error or 1 warning of a workflow. It holds no value of the workflow."
			+ " The 1 exception is the message of script-syntax, which can repeat a word of the code of the script.")
	public record Entry(
			@Schema(description = "Only for a part of a node, and for an entry of the order that names a node of the"
					+ " workflow: the alias of the node.")
			@JsonInclude(JsonInclude.Include.NON_NULL) String alias,
			@Schema(description = "The JSON Pointer (RFC 6901) of the incorrect part in the body, for example"
					+ " /draft/nodes/createCI_1/connector. For a missing field, the JSON Pointer that the field would"
					+ " have.") String path,
			@Schema(description = "The code: unknown-field, missing-field, wrong-type, outside-limits,"
					+ " control-character, invalid-value, above-admin-limit, invalid-alias, invalid-input-name,"
					+ " script-outside-limits, script-syntax, script-service-missing, script-not-permitted, unknown-marker,"
					+ " invalid-expression, expression-function, expression-pattern, expression-outside-limits,"
					+ " placeholder-not-usable,"
					+ " expression-not-permitted, reference-in-quoted-text, reference-in-code,"
					+ " placeholder-in-script-input, node-not-in-order, alias-repeated,"
					+ " alias-unknown, order-too-deep, invalid-reference, reference-unknown-node,"
					+ " reference-not-before, reference-outside-loop, round-selector-count, url-parameter-mismatch,"
					+ " query-name-reference, query-name-repeated, clear-text-credential,"
					+ " connector-not-usable, global-variable-not-usable, global-variable-outside-limit,"
					+ " global-variable-path-empty, secret-not-in-header, secret-address-refused,"
					+ " secret-read-by-reference, credential-not-secret, content-type-mismatch or"
					+ " block-empty. The codes block-empty, content-type-mismatch, reference-in-quoted-text,"
					+ " reference-in-code, placeholder-in-script-input,"
					+ " global-variable-path-empty and credential-not-secret are warnings. The codes connector-not-usable,"
					+ " placeholder-not-usable, global-variable-not-usable, global-variable-outside-limit,"
					+ " secret-not-in-header and secret-address-refused are each an error for a new node and for a changed"
					+ " node, and a warning for a node without a change and in a read. But when an OpenCelium user who is not"
					+ " the owner changes the order, or adds, changes or removes a node, connector-not-usable and"
					+ " global-variable-not-usable are an error for each node. The code above-admin-limit is an error for a"
					+ " new or changed setting, and a warning for a setting without a change and in a read. The codes"
					+ " script-syntax and script-service-missing are an error for a new node and for a changed node, and a"
					+ " node without a change does not get them. Each other code is an error.") String code,
			@Schema(description = "The fixed message of the code. For above-admin-limit, it also has the setting key and"
					+ " the number of the limit, for example 24 hours. For a full log that is not permitted, it has only"
					+ " the setting key. For script-syntax, it is the cause as the script engine gives it, 200 characters or"
					+ " less, and the fixed message only when core cannot read the cause.") String message,
			@Schema(description = "Only for the codes invalid-expression, expression-function, expression-pattern,"
					+ " expression-outside-limits and placeholder-not-usable: the index of the first incorrect character in"
					+ " the text of the expression, from 0. It counts the characters as JavaScript does. For a missing end,"
					+ " it is the length of the text. For an incorrect function, it is the start of the function. For an"
					+ " incorrect pattern, it is the start of the value after matches. For placeholder-not-usable, it is"
					+ " the opening brace of the first placeholder that names no public item of the connector. For too many"
					+ " characters of the expression, it is 0. For too many parentheses, lists and functions in each other,"
					+ " it is the start of the first one above the limit. For a number with too many digits and for a"
					+ " pattern above a limit, it is the start of the number or of the pattern.")
			@JsonInclude(JsonInclude.Include.NON_NULL) Integer position,
			@Schema(description = "Only for the code script-syntax: the number of the line with the error in the code of the"
					+ " script, from 1. An error in a regular expression can have no line.")
			@JsonInclude(JsonInclude.Include.NON_NULL) Integer line) {

		/** Only the code: the path repeats keys of the body, and the text of an error response shows each entry. */
		@Override
		public String toString() {
			return "Entry[code=" + code + "]";
		}

	}

}
