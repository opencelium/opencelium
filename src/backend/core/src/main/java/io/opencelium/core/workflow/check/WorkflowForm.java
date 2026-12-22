package io.opencelium.core.workflow.check;

import java.util.List;
import java.util.Map;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * The form of the body of a workflow in the OpenAPI document. No endpoint reads this type: the check reads the body as
 * a map, so that it can name each incorrect field.
 *
 * @param name        the workflow name
 * @param description the description
 * @param draft       the nodes, their order and the layout
 */
@Schema(name = "WorkflowForm", description = "A workflow. The fields key, owner and warnings of a read form have no"
		+ " effect. The body has no other field.")
record WorkflowForm(
		@Schema(description = "The workflow name: 1 to 100 characters without a control character.",
				requiredMode = Schema.RequiredMode.REQUIRED) String name,
		@Schema(description = "A text of 1,000 characters or less, or null.") String description,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) DraftForm draft) {

	/**
	 * @param nodes  the nodes by alias
	 * @param order  the entries of the order
	 * @param layout the drawing data by alias
	 */
	@Schema(name = "WorkflowDraft", description = "The nodes, their order and the layout, in 100 levels or less. A"
			+ " number has 34 digits or less, and a key does not hold the character U+0000.")
	record DraftForm(
			@Schema(description = "1 node or more, by alias. An alias has 1 to 100 characters: first a letter, and then"
					+ " letters, digits, _ and -. The words global and webhook are reserved.",
					requiredMode = Schema.RequiredMode.REQUIRED) Map<String, NodeForm> nodes,
			@Schema(description = "The order of the nodes: a list of entries, each with the alias of 1 node.",
					requiredMode = Schema.RequiredMode.REQUIRED) List<Object> order,
			@Schema(description = "The drawing data of the workflow editor, by alias.") Map<String, Object> layout) {

	}

	/**
	 * @param type        the node type, which gives the other fields
	 * @param name        the name of the node
	 * @param connector   the connector key
	 * @param operation   the ID of an operation of the invoker
	 * @param method      the HTTP method
	 * @param url         the URL
	 * @param protocol    the protocol
	 * @param contentType the media type of the body of the request
	 * @param request     the values of the request
	 * @param condition   the expression of an IF node
	 * @param items       the expression of a LOOP node
	 * @param concurrency the number of rounds at the same time
	 */
	@Schema(name = "WorkflowNode", description = "1 node. Its type gives its other fields: a field that the type does"
			+ " not have is an error.")
	record NodeForm(
			@Schema(description = "The node type.", requiredMode = Schema.RequiredMode.REQUIRED,
					allowableValues = { "operation", "request", "if", "loop", "parallel" }) String type,
			@Schema(description = "The name of the node, a text of 100 characters or less.") String name,
			@Schema(description = "Necessary in an operation node, and only there: the connector key.")
			String connector,
			@Schema(description = "Only in an operation node: the ID of the operation of the invoker that the node"
					+ " comes from. Core does not examine it.") String operation,
			@Schema(description = "Necessary in an operation node and in a request node, and only there: the HTTP"
					+ " method.") String method,
			@Schema(description = "Necessary in an operation node and in a request node, and only there: the URL. It"
					+ " starts with http://, with https:// or with a reference, and in an operation node also with a"
					+ " placeholder.") String url,
			@Schema(description = "Only in an operation node and in a request node: the protocol.",
					allowableValues = "http") String protocol,
			@Schema(description = "Only in an operation node and in a request node: the media type of the body of the"
					+ " request.", defaultValue = "application/json") String contentType,
			@Schema(description = "Only in an operation node and in a request node: the values of the request.")
			RequestForm request,
			@Schema(description = "Necessary in an if node, and only there: the condition, an expression.")
			String condition,
			@Schema(description = "Necessary in a loop node, and only there: the expression that gives the list.")
			String items,
			@Schema(description = "Only in a loop node: the number of rounds that can execute at the same time.",
					minimum = "1", maximum = "50") Integer concurrency) {

	}

	/**
	 * @param path   the values of the {@code :name} parts of the URL
	 * @param query  the query parameters
	 * @param header the headers
	 * @param body   the body
	 */
	@Schema(name = "WorkflowNodeRequest", description = "The values of a request. Each value is a JSON value, and an"
			+ " object with only the key $oc_expr and a text is an expression.")
	record RequestForm(@Schema(description = "The value of each :name part of the URL, by name.")
			Map<String, Object> path, @Schema(description = "The query parameters, by name.") Map<String, Object> query,
			@Schema(description = "The headers, by name.") Map<String, Object> header,
			@Schema(description = "The body, any JSON value.") Object body) {

	}

}
