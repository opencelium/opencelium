package io.opencelium.core.workflow.shared;

import java.util.List;
import java.util.Map;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * Only for the OpenAPI document: the endpoints read the body as a {@link WorkflowBody}, so that core can name each
 * incorrect field.
 */
@Schema(name = "WorkflowForm", description = "A workflow. The fields owner, access, appliedSettings and warnings of a"
		+ " read form have no effect, and the field key has an effect only in the check of a workflow. The body has no"
		+ " other field.")
public record WorkflowForm(
		@Schema(description = "The workflow name: 1 to 100 characters without a control character and without half of a"
				+ " surrogate pair. The workflow names of 1 owner are different, and the comparison is not"
				+ " case-sensitive.", requiredMode = Schema.RequiredMode.REQUIRED) String name,
		@Schema(description = "A text of 1,000 characters or less without half of a surrogate pair, or null.")
		String description,
		@Schema(description = "The settings of the workflow, which are no part of the draft. A body without this field has"
				+ " no choice, so a change of the full workflow without it removes each choice.") SettingsForm settings,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) DraftForm draft,
		@Schema(description = "Only for the check of a workflow: the key of a stored workflow, for a comparison of the"
				+ " settings and the nodes with it. Null is no key. A make and a change ignore the field.") String key) {

	@Schema(name = "WorkflowSettings", description = "The settings of a workflow. Each field is a choice of the OpenCelium"
			+ " user, and it is optional: without a choice, the default applies. A field with null is an error. An"
			+ " installation admin sets a limit for the longest run time and for the full log. A new or changed choice above"
			+ " an admin limit is an error, and a choice without a change gives only a warning.")
	record SettingsForm(
			@Schema(description = "The time zone of the schedules and of the date functions: a name of the IANA time zone"
					+ " database that the Java of core has, for example Europe/Berlin or UTC. The name is case-sensitive. An"
					+ " offset, for example +02:00, is an error, because it does not know the summer time.")
			String timeZone,
			@Schema(description = "The longest run time in seconds, a whole number up to the setting"
					+ " runs.max-duration-hours, where 1 hour is 3600 seconds. A longer run fails.", minimum = "1")
			Long maxDurationSeconds,
			@Schema(description = "The result of a start of a workflow that has an open run, for each start that is not a"
					+ " test run. With parallel, the new run starts immediately. With wait, it starts after the open run."
					+ " With skip, it does not start.", allowableValues = { "parallel", "wait", "skip" }) String secondStart,
			@Schema(description = "The choices for the full log. An object without a field has no choice.")
			FullLogForm fullLog) {

	}

	@Schema(name = "WorkflowFullLog", description = "The choices for the full log, which has the requests and the responses"
			+ " of a run. Each field is optional, and a field with null is an error.")
	record FullLogForm(
			@Schema(description = "With true, the run log keeps the requests and the responses. The setting"
					+ " runs.full-log-permitted must permit it.") Boolean enabled,
			@Schema(description = "The number of full logs of successful runs that core keeps, a whole number up to the"
					+ " setting runs.max-full-logs.", minimum = "0") Integer keepSuccessful,
			@Schema(description = "The number of full logs of failed runs that core keeps, a whole number up to the setting"
					+ " runs.max-full-logs.", minimum = "0") Integer keepFailed) {

	}

	@Schema(name = "WorkflowDraft", description = "The nodes, their order and the layout, in 100 levels or less. A"
			+ " number has 34 digits or less and an exponent that the database keeps without a change: core refuses"
			+ " 1E+6144. A text and a key have no half of a surrogate pair, and a key does not hold the character U+0000."
			+ " The references have 1000 filter conditions or less together: each ?, && and || in their paths counts."
			+ " An expression has 10000 characters or less, and 50 parentheses or less in each other. A number in it has"
			+ " 34 digits or less, and 4 digits or less in its exponent.")
	public record DraftForm(
			@Schema(description = "1 node or more, by alias. An alias has 1 to 100 characters: first a letter, and then"
					+ " letters, digits, _ and -. The words global, webhook and run are reserved.",
					requiredMode = Schema.RequiredMode.REQUIRED) Map<String, NodeForm> nodes,
			@Schema(description = "The order of the nodes: a list of entries, in 20 levels or less. The entries of this"
					+ " list are the first level, and the entries in a list of an entry are 1 level more. The order"
					+ " names each node 1 time.", requiredMode = Schema.RequiredMode.REQUIRED) List<EntryForm> order,
			@Schema(description = "The drawing data of the workflow editor, by alias. Core does not keep an entry of an"
					+ " alias that no node has.") Map<String, Object> layout) {

	}

	@Schema(name = "WorkflowEntry", description = "1 entry of the order. The type of its node gives its other fields: a"
			+ " field that the type does not have is an error.")
	record EntryForm(
			@Schema(description = "The alias of the node.", requiredMode = Schema.RequiredMode.REQUIRED) String alias,
			@Schema(description = "Necessary for an if node, and only there: the entries for a true condition. The list"
					+ " can be empty, but an if without an entry in its 2 lists gives a warning.") List<EntryForm> then,
			@Schema(name = "else", description = "Necessary for an if node, and only there: the entries for a false"
					+ " condition. The list can be empty.") List<EntryForm> otherwise,
			@Schema(description = "Necessary for a loop node, and only there: the entries of each round. An empty list"
					+ " gives a warning.") List<EntryForm> body,
			@Schema(description = "Necessary for a parallel node, and only there: 2 branches or more, each a list of"
					+ " entries. An empty branch gives a warning.") List<List<EntryForm>> branches) {

	}

	@Schema(name = "WorkflowNode", description = "1 node. Its type gives its other fields: a field that the type does"
			+ " not have is an error.")
	record NodeForm(
			@Schema(description = "The node type.", requiredMode = Schema.RequiredMode.REQUIRED,
					allowableValues = { "operation", "request", "script", "if", "loop", "parallel" }) String type,
			@Schema(description = "The name of the node, a text of 100 characters or less.") String name,
			@Schema(description = "Necessary in an operation node, and only there: the connector key. The OpenCelium user"
					+ " needs the access level execute on the connector. In a change of a workflow, a node without a"
					+ " change gives only a warning when the OpenCelium user does not have it.")
			String connector,
			@Schema(description = "Only in an operation node: the ID of the operation of the invoker that the node"
					+ " comes from. Core does not examine it.") String operation,
			@Schema(description = "Necessary in an operation node and in a request node, and only there: the HTTP"
					+ " method. It goes out as it is here and holds no reference.") String method,
			@Schema(description = "Necessary in an operation node and in a request node, and only there: the URL, a text"
					+ " or a script. A text starts with http://, with https:// or with a reference, and in an operation node"
					+ " also with a placeholder. A username and a password in it must each have a reference, or in an"
					+ " operation node a placeholder. The name of a query parameter in it holds no reference. A script gives"
					+ " the full URL with its address. Such a URL has no :name part, so request.path has no name then, and no"
					+ " header of the node can hold a secret global variable.",
					oneOf = { String.class, FieldScriptForm.class }) Object url,
			@Schema(description = "Only in an operation node and in a request node: the protocol.",
					allowableValues = "http") String protocol,
			@Schema(description = "Only in an operation node and in a request node: the media type of the body of the"
					+ " request, which gives the format of the body. Without a readable media type here, the header"
					+ " Content-Type gives the format, and without that header the format is application/json. A media"
					+ " type with a reference, or in an operation node with a placeholder, gives no format. A reference"
					+ " here follows the same rules as in the URL, so it cannot name a secret global variable.")
			String contentType,
			@Schema(description = "Only in an operation node and in a request node: the values of the request.")
			RequestForm request,
			@Schema(description = "Only in an operation node and in a request node: the time limit of each request of the"
					+ " node, in seconds. Without it, the time limit of the connector applies, or 30 seconds in a request"
					+ " node. An authentication step always has the time limit of the connector.",
					minimum = "1", maximum = "300") Integer timeoutSeconds,
			@Schema(description = "Only in an operation node and in a request node: the repeat of a failed request."
					+ " Without it, a failed request does not go out again. A repeat is possible when the request got no"
					+ " connection or no full response in its time limit, and after the status codes 408, 429, 500, 502,"
					+ " 503 and 504, also of an authentication step. In an operation node, a repeat is also possible"
					+ " after each other status code from 400 to 599 when the response has a correct header"
					+ " Retry-After, and after each response for which a refusal rule of the invoker applies, also with"
					+ " a status code from 200 to 299."
					+ " A repeat has the same values as the first request. In a list with pages, each page has its own"
					+ " tries. With the method POST or PATCH, the field gives a warning.") RetryForm retry,
			@Schema(description = "Only in an operation node and in a request node: what a failed request does. With stop,"
					+ " the run fails. With continue, the node is failed, and the next entry starts. An incorrect node, for"
					+ " example with a missing value, stops the run in each case. A later node can read the reference"
					+ " {#createCI_1.failed}, which gives true or false.", allowableValues = { "stop", "continue" },
					defaultValue = "stop") String onError,
			@Schema(description = "Only in an operation node and in a request node: a list of the body that the node"
					+ " sends in more than 1 request, 1 request after the other. The format of the body must be JSON. A node"
					+ " whose operation reads pages cannot have it, and a run of such a node fails. A failed request makes"
					+ " the node failed, and onError of the node then decides if the run fails. A later node reads each"
					+ " request of such a node with a request selector, which comes after the round selectors: [*] for"
					+ " all requests, or the number of 1 request, for example {#createCI_1[*].rs.body.$.id}. Only"
					+ " failed can be without it: {#createCI_1.failed} is true if 1 request or more failed.")
			SplitForm split,
			@Schema(description = "Necessary in a script node, and only there: the code, which is the body of 1 JavaScript"
					+ " function in the strict mode. It has more than white space, and 50,000 characters or less. All"
					+ " scripts of a workflow together have 500,000 characters or less, and a workflow has 500 scripts or"
					+ " less. Core examines the code of a new or changed node and does not run it. A syntax error, also of"
					+ " code that closes the function, refuses the workflow. The code reads each input as a"
					+ " variable with the name of the input, and the statement return gives the result to later nodes. A run"
					+ " replaces no reference and no placeholder in the code, so code with {#, the start of a reference,"
					+ " gives a warning.") String code,
			@Schema(description = "Only in a script node: the inputs of the code, by name, 50 or less. A name has 1 to 100"
					+ " characters: first a letter, and then letters, digits and _. It is not a reserved word of the strict"
					+ " mode of JavaScript, for example class or let, and it is not eval, arguments or await. Each value is"
					+ " a JSON value, and an object with only the key $oc_expr and a text is an expression. A text can hold"
					+ " references, by the rules of a text in a request. A script gets no secret, so no input can name a"
					+ " secret global variable. A placeholder outside an expression is only a text, and an expression cannot"
					+ " have a placeholder, because the node has no connector. No input can be or hold a script.")
			Map<String, Object> inputs,
			@Schema(description = "Necessary in an if node, and only there: the condition. A text is an expression. It"
					+ " cannot have a placeholder, because the node has no connector. A script gives the value of the"
					+ " condition.", oneOf = { String.class, FieldScriptForm.class }) Object condition,
			@Schema(description = "Necessary in a loop node, and only there: the list. A text is an expression that gives"
					+ " it. It cannot have a placeholder, because the node has no connector. A script gives the list too.",
					oneOf = { String.class, FieldScriptForm.class }) Object items,
			@Schema(description = "Only in a loop node: the number of rounds that can execute at the same time.",
					minimum = "1", maximum = "50") Integer concurrency) {

	}

	@Schema(name = "WorkflowRetry", description = "The repeat of a failed request. The 2 fields are whole numbers and"
			+ " hold no reference.")
	record RetryForm(
			@Schema(description = "The largest number of tries, with the first request.",
					requiredMode = Schema.RequiredMode.REQUIRED, minimum = "2", maximum = "10") Integer maxAttempts,
			@Schema(description = "The wait before the second try in seconds. Each next wait is 2 times the wait before"
					+ " it, and 3600 seconds or less.", requiredMode = Schema.RequiredMode.REQUIRED, minimum = "1",
					maximum = "300") Integer delaySeconds) {

	}

	@Schema(name = "WorkflowSplit", description = "The list of the body that a node sends in parts. The other fields of"
			+ " the body are the same in each request.")
	record SplitForm(
			@Schema(description = "The place of the list in the body: a definite path, for example $.tickets or"
					+ " $.tickets[0].notes, or $ for the full body. A reference, an expression or a script at this place gives"
					+ " the full list, and null is an empty list. An array with 1 entry at this place describes 1 element:"
					+ " each element of the source list gives 1 element. The source list is the list at the first [*],"
					+ " filter or slice of a reference, and the references of the entry need exactly 1. A reference with it"
					+ " takes its value from the current element. Another array is not permitted at this place.",
					requiredMode = Schema.RequiredMode.REQUIRED) String list,
			@Schema(description = "The largest number of elements in 1 request. Without it, there is no limit.",
					minimum = "1", maximum = "100000") Integer maxItems,
			@Schema(description = "The largest size of the body of 1 request, in bytes of UTF-8, with the other fields of"
					+ " the body. A placeholder counts with its text in the node. An element that is too large for a request"
					+ " of its own does not go out, and the run record has its number. Without it, there is no limit.",
					minimum = "1000", maximum = "100000000") Integer maxBytes,
			@Schema(description = "What a failed request does to the other requests of the node. With stop, no next request"
					+ " goes out. With continue, the next request goes out, but not after a failed authentication step or the"
					+ " status code 401.", allowableValues = { "stop", "continue" },
					defaultValue = "stop") String onError,
			@Schema(description = "The effect of an empty list. With skip, the node sends no request. With send, it sends 1"
					+ " request with the empty list.", allowableValues = { "skip", "send" }, defaultValue = "skip")
			String whenEmpty) {

	}

	@Schema(name = "WorkflowFieldScript", description = "A script that gives the value of 1 field: an object with only the"
			+ " key $oc_script. It can be the full url, condition or items, the value of 1 path parameter, query parameter"
			+ " or header, the full body, or a value in the body.")
	record FieldScriptForm(
			@Schema(name = "$oc_script", description = "The code and the inputs of the script.",
					requiredMode = Schema.RequiredMode.REQUIRED) ScriptForm script) {

	}

	@Schema(name = "WorkflowScript", description = "The code and the inputs of a script. The 2 fields have the rules of the"
			+ " same fields of a script node.")
	record ScriptForm(
			@Schema(description = "The code, which is the body of 1 JavaScript function in the strict mode. The statement"
					+ " return gives the value of the field.", requiredMode = Schema.RequiredMode.REQUIRED) String code,
			@Schema(description = "The inputs of the code, by name, 50 or less. In an operation node, an expression in an"
					+ " input can name a public item of the connector, for example {url}. A placeholder outside an"
					+ " expression is only a text there, and it gives a warning.") Map<String, Object> inputs) {

	}

	@Schema(name = "WorkflowNodeRequest", description = "The values of a request. Each value is a JSON value, and an"
			+ " object with only the key $oc_expr and a text is an expression. An object with only the key $oc_script is a"
			+ " script, with the form of WorkflowFieldScript. The full path, query or header cannot be an expression or a"
			+ " script. A text can hold references, for example {#createCI_1.rs.body.$.id} for a value of the"
			+ " response of a node before this node, {#createCI_1.rs.body} for the full body of that response,"
			+ " {#script_1.result.$.open} for a value of the result of a script node before this node,"
			+ " {#loop_1.item} for the full element of the round, or"
			+ " {#global.limit} for the value of a global variable. In an"
			+ " expression, a reference in a quoted text is only a text and gives a warning. A placeholder in an expression,"
			+ " for example {url}, names a public item of the connector of the node, so an expression of a request node"
			+ " cannot have one. The OpenCelium user needs the"
			+ " access level execute on the global variable, and its name is case-sensitive. The workflow limit of the"
			+ " global variable, if it has one, must have the workflow.")
	record RequestForm(
			@Schema(description = "The value of each :name part in the path of the URL, by name. The names here and in"
					+ " the URL are the same. A URL that is a script has no such part.") Map<String, Object> path,
			@Schema(description = "The query parameters, by name. A name holds no reference, and it is not in the query"
					+ " string of the URL.") Map<String, Object> query,
			@Schema(description = "The headers, by name. A name holds no reference. A header Content-Type goes out as"
					+ " it is here. It gives a warning when the field contentType of the node gives another format. Each"
					+ " value of Authorization, Proxy-Authorization and Cookie must have a reference, or in an operation"
					+ " node a placeholder, for example {token}. In an expression, it must be outside a quoted text. No"
					+ " value of these 3 headers can be or hold a script. Only a header of a request node can hold a"
					+ " secret global variable, but not in an input of a script. The address of the URL of that node must be"
					+ " an address of the secret global variable, and no reference can read the headers of that node.")
			Map<String, Object> header,
			@Schema(description = "The body, any JSON value.") Object body) {

	}

}
