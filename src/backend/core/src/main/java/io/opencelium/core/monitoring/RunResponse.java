package io.opencelium.core.monitoring;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * The JSON form of a run record, as the body of a response. The start of a workflow, the stop of a run and the read of a run
 * record give the same form. Each field is in the body, also a field with {@code null}. Each time is in ISO 8601 and in UTC.
 *
 * @param run         the run ID
 * @param workflow    the workflow of the run
 * @param startedBy   who started the run
 * @param requestedAt the time of the request, for example {@code 2030-01-02T02:00:00Z}
 * @param startBefore the latest start time
 * @param state       the state: {@code waiting}, {@code running}, {@code completed}, {@code failed} or {@code stopped}
 * @param startedAt   the time at which the engine started to execute the nodes, or {@code null}
 * @param endedAt     the end of the run, or {@code null}
 * @param stop        the first stop by an OpenCelium user, or {@code null}
 * @param nodes       each node by its alias, or {@code null}
 * @param errors      the reasons of a failed run, or the errors of a stopped run, and the errors of the nodes whose failure
 *                    did not stop the run
 */
@JsonInclude(JsonInclude.Include.ALWAYS)
@Schema(name = "Run", description = "The run record of a run. Each field is in the body, also a field with null.")
public record RunResponse(@Schema(description = "The run ID.") String run,
		@Schema(description = "The workflow of the run.") Workflow workflow,
		@Schema(description = "Who started the run.") Sender startedBy,
		@Schema(description = "The time of the request that started the run in ISO 8601 and in UTC, for example"
				+ " 2030-01-02T02:00:00Z.") String requestedAt,
		@Schema(description = "The latest start time in ISO 8601 and in UTC. A run that did not start before this time is"
				+ " failed. It is no limit for a run that started. The setting runs.max-wait-minutes at the time of the"
				+ " start gives the length of the wait.")
		String startBefore,
		@Schema(description = "The state of the run: waiting (the run did not start yet: it waits for its turn, or core"
				+ " examines it and gives it to the engine), running (the engine executes the nodes, also after a stop until"
				+ " the open requests and scripts end), completed (the run ended after its last node;"
				+ " errors can still have the errors of nodes with the onError continue), failed (an error stopped the run) or"
				+ " stopped (an OpenCelium user stopped the run). The states completed, failed and stopped"
				+ " do not change, and core does not start such a run again.") String state,
		@Schema(description = "The time at which the engine started to execute the nodes in ISO 8601 and in UTC; null for a"
				+ " run that did not come to this time.") String startedAt,
		@Schema(description = "The end of the run in ISO 8601 and in UTC; null for a run that did not end. After a crash of"
				+ " core, it is the last time at which core wrote the run record.")
		String endedAt,
		@Schema(description = "The first stop of the run by an OpenCelium user; null for a run without a stop. A run that"
				+ " ended before the stop prevented something has another state than stopped.") Stop stop,
		@Schema(description = "Each node of the workflow version of the run, by its alias; null until the engine"
				+ " reports the result of its examination of the workflow. During the run, the change of a node shows 2 seconds"
				+ " later or earlier, and later than this only when the database does not accept the write.")
		Map<String, Node> nodes,
		@Schema(description = "The reasons of a failed run, or the errors of a stopped run after its stop. After them,"
				+ " also for a completed run, the errors of the nodes that failed with the onError continue, in the order in"
				+ " which these nodes ended. All together are 100 or less, and the last errors above it are not here. Empty"
				+ " for a run that did not end.")
		List<Reason> errors) {

	public static RunResponse of(RunView run) {
		return new RunResponse(run.run(), Workflow.of(run.workflow()),
				new Sender(run.startedBy().kind(), run.startedBy().username()), run.requestedAt().toString(),
				run.startBefore().toString(), run.state().text(), textOf(run.startedAt()), textOf(run.endedAt()),
				Stop.of(run.stop()), Node.of(run.nodes()), run.errors().stream().map(Reason::of).toList());
	}

	private static String textOf(Instant time) {
		return time == null ? null : time.toString();
	}

	/** Without the workflow name and the usernames: Spring writes the body of a response to the log. */
	@Override
	public String toString() {
		return "RunResponse[run=" + run + ", state=" + state + "]";
	}

	/**
	 * @param key      the workflow key
	 * @param name     the workflow name at the start, and from the turn of the run on, the one of the version of the run
	 * @param revision the revision number of the version of the run, or {@code null}
	 */
	@Schema(name = "RunWorkflow", description = "The workflow of a run. A run uses the last saved version at its turn. A"
			+ " later change of the workflow does not change these fields.")
	record Workflow(@Schema(description = "The workflow key.") String key,
			@Schema(description = "The workflow name at the start of the run. From the turn of the run on, it is the name"
					+ " of the version that the run uses.") String name,
			@Schema(description = "The revision number of the version that the run uses; null until core reads the"
					+ " workflow at the turn of the run.")
			Long revision) {

		static Workflow of(WorkflowOfRun workflow) {
			return new Workflow(workflow.key(), workflow.name(), workflow.revision());
		}

	}

	/**
	 * @param kind     the kind of the sender
	 * @param username the username at the start
	 */
	@Schema(name = "RunSender", description = "Who started a run.")
	record Sender(@Schema(description = "The kind of the sender: user, for an OpenCelium user.") String kind,
			@Schema(description = "The username of the OpenCelium user at the start of the run. It stays after a delete of"
					+ " the OpenCelium user.") String username) {

	}

	/**
	 * @param username    the username at the time of the stop
	 * @param requestedAt the time of the stop
	 */
	@Schema(name = "RunStop", description = "The stop of a run by an OpenCelium user.")
	record Stop(@Schema(description = "The username of the OpenCelium user at the time of the stop. It stays after a"
			+ " delete of the OpenCelium user.") String username,
			@Schema(description = "The time of the stop in ISO 8601 and in UTC, for example 2030-01-02T02:00:03Z.")
			String requestedAt) {

		private static Stop of(StopRequest stop) {
			return stop == null ? null : new Stop(stop.username(), stop.requestedAt().toString());
		}

	}

	/**
	 * @param state      the state of the node
	 * @param startedAt  the start of the node; not in the JSON form for a node that did not start
	 * @param endedAt    the end of the node; not in the JSON form for a node that did not end
	 * @param statusCode the status code of the last response; not in the JSON form for a node without a response
	 * @param branch     the branch that an IF selected; not in the JSON form for each other node
	 */
	@Schema(name = "RunNode", description = "A node of a run. It never holds a value of the run.")
	record Node(
			@Schema(description = "The state of the node: not-started (the run did not start the node), running (the node"
					+ " started and has no result yet), done (the node has its result), failed (the node has an error, and after"
					+ " the end of the run errors has it with the alias of the node) or stopped (the run stopped after the start"
					+ " of the node and before its result, for example between 2 pages of a list, during the condition of an if,"
					+ " before a script, or between a script and the request).")
			String state,
			@Schema(description = "Only for a node that started: the start of the node in ISO 8601 and in UTC.")
			@JsonInclude(JsonInclude.Include.NON_NULL) String startedAt,
			@Schema(description = "Only for a node that ended: the end of the node in ISO 8601 and in UTC.")
			@JsonInclude(JsonInclude.Include.NON_NULL) String endedAt,
			@Schema(description = "Only for a node that ended with a response: the status code of the last response of the"
					+ " external system, for example 200. The response to an authentication step does not count.")
			@JsonInclude(JsonInclude.Include.NON_NULL) Integer statusCode,
			@Schema(description = "Only for an if whose condition gave a truth value: the branch that the condition selected,"
					+ " then for true or else for false.")
			@JsonInclude(JsonInclude.Include.NON_NULL) String branch) {

		private static Map<String, Node> of(Map<String, RunNode> run) {
			if (run == null) {
				return null;
			}
			Map<String, Node> nodes = new LinkedHashMap<>();
			run.forEach((alias, node) -> nodes.put(alias, new Node(node.state().text(), textOf(node.startedAt()),
					textOf(node.endedAt()), node.statusCode(), node.branch() == null ? null : node.branch().text())));
			return nodes;
		}

	}

	/**
	 * @param code       the code of the reason
	 * @param message    the reason as a text
	 * @param alias      the alias of the node; not in the JSON form for a reason for the full run
	 * @param path       the JSON Pointer of the part of the node or of the setting of the workflow; not in the JSON form for
	 *                   each other reason
	 * @param position   the index in the text of an expression; not in the JSON form for each other reason
	 * @param line       the number of the line in the code of a script; not in the JSON form for each other reason
	 * @param error      the name of the error that stopped a script; not in the JSON form for each other reason
	 * @param reason     why the run has no value for a field; not in the JSON form for each other reason
	 * @param step       the ID of the authentication step that failed; not in the JSON form for each other reason
	 * @param statusCode the status code of the response to a failed request; not in the JSON form for each other reason
	 * @param errorId    the ID of an internal error; not in the JSON form for each other reason
	 * @param missing    the names of required items without a value; not in the JSON form when there is no name
	 */
	@Schema(name = "RunError", description = "An error of a run: a reason why the run failed, an error of a node that was"
			+ " open at the stop of the run, or the error of a node with the onError continue. It never holds a value of the"
			+ " workflow, of the run, of a connector or of a global variable.")
	record Reason(@Schema(description = "The code of the reason. For the full run: sender-locked (the OpenCelium user who"
			+ " started the run is locked or does not exist), owner-locked (the owner of the workflow"
			+ " is locked or does not exist), workflow-not-found (somebody deleted the workflow before the turn of the"
			+ " run), start-too-late (the run did not start before its latest start time),"
			+ " job-message-too-large (the job message of the run or its data is above its limit),"
			+ " transport-not-available (the settings have a"
			+ " broker connection, and core cannot give the run to the broker), data-not-readable (core cannot read or"
			+ " decrypt a secret of the run), job-message-refused (the engine cannot open the job message of the run),"
			+ " script-not-supported (the workflow has a script as the items of a loop, which the"
			+ " engine cannot run, or it has a script and the installation has no script engine), database-lost (core could"
			+ " not write the run record for 4 minutes, so core stopped the run), process-ended (the process of core ended"
			+ " between the turn and the end of the run;"
			+ " this code is also for each node that was open, and the external system possibly got a request of it),"
			+ " run-too-long (the run did not end in its longest run time; the message has the limit), incorrect-value (the"
			+ " Java of the engine does not know the time zone of a workflow with a script; the reason has the path of this"
			+ " setting) or internal-error"
			+ " (core has a defect at the turn of the run, the engine has a defect, or the memory is not sufficient; this"
			+ " code can also be for 1 node)."
			+ " For 1 node: connector-not-usable"
			+ " (no connector has the connector key of the node, or the owner of the workflow does not have the access"
			+ " level execute on the connector), values-missing (a required item of the"
			+ " connector has no value) or global-variable-not-usable (no global variable has a name that the node uses, the"
			+ " owner of the workflow does not have the access level execute on it, or its workflow limit does not have the"
			+ " workflow; the message has the name). For 1 node, from the examination of the engine before the first request:"
			+ " loop-not-supported (the engine cannot execute a loop); incorrect-value, wrong-type, no-address or"
			+ " unknown-format (a field of the request, or an authentication step that the node needs, is incorrect, or an"
			+ " input of a script has a number with more than 1,000 digits, which gives incorrect-value);"
			+ " new-address (the connector, or a secret global variable in a header, does not accept the address of the"
			+ " request); secret-place (a secret global variable is outside a header of a raw request, or in an input of a"
			+ " script); script-syntax (the code of a script has a syntax error); script-outside-limits (the examination of"
			+ " the code of a script is above a limit, and the engine examined no more codes after it); or the code that the"
			+ " check of a workflow gives for an incorrect expression or reference: invalid-expression, expression-function,"
			+ " expression-pattern,"
			+ " expression-outside-limits, invalid-reference, reference-unknown-node, reference-not-before,"
			+ " reference-outside-loop or round-selector-count. For 1 node, during the run: status-code (the status code of"
			+ " the response is outside 2XX), timeout (the full response did not come in the time limit), no-connection"
			+ " (the engine cannot connect to the host), tls (the TLS connection failed), proxy (the engine cannot connect to"
			+ " the proxy, or the proxy refuses the request) or too-large (the response is above the size limit of the run);"
			+ " error-condition (an error condition of the invoker applies to the response) or no-value (the response to an"
			+ " authentication step has no value for an item of the connector); too-many-pages (the list has more pages than"
			+ " the limit of the run), repeated-page (the list gives a page again) or next-address (the next URL of the list"
			+ " has another address than the first request); missing-value (a field reads a value that the run does not have)"
			+ " or above-limit (a value is above a limit of the run, or a script needs more time or more memory than a limit"
			+ " permits; for a script, the message has the setting key and the limit, or it names the process; for a result that is"
			+ " too large, it names the possible causes); wrong-result"
			+ " (the condition of an if gives another value than true or false, or a script gives no value that JSON can have,"
			+ " for example because its code has no return); script-failed (the code of a script stopped with an error);"
			+ " secret-in-request (a field reads the headers of a"
			+ " request with a secret global variable) or secret-not-permitted (an expression uses a secret global variable in"
			+ " an operation that does not copy it); or incorrect-value, wrong-type, no-address, new-address or"
			+ " unknown-format, as in the examination, for a field or an input of a script with a value of the run or of the"
			+ " connector.") String code,
			@Schema(description = "The reason as a text for a person. The HTTP client reads the code, not the text.")
			String message,
			@Schema(description = "Only for a reason at a node: the alias of the node.")
			@JsonInclude(JsonInclude.Include.NON_NULL) String alias,
			@Schema(description = "Only for a reason at a node or at a setting of the workflow: the JSON Pointer (RFC 6901)"
					+ " of this part in the body of the workflow, for example /draft/nodes/createCI_1/connector or"
					+ " /settings/timeZone. For a part of a node whose path is very long, it is the path of the node.")
			@JsonInclude(JsonInclude.Include.NON_NULL) String path,
			@Schema(description = "Only for a reason in an expression: the index of the incorrect character, or of the start"
					+ " of the incorrect part, in the text of the expression, from 0. A character is 1 UTF-16 unit. A reference"
					+ " in an expression that the engine cannot read has no position.")
			@JsonInclude(JsonInclude.Include.NON_NULL) Integer position,
			@Schema(description = "Only for a reason in the code of a script: the number of the line in the code, from 1. The"
					+ " script engine does not know the line of each error. Then the reason does not have this field, for example"
					+ " for an error in a regular expression, or it has the line of an earlier part of the code.")
			@JsonInclude(JsonInclude.Include.NON_NULL) Integer line,
			@Schema(description = "Only for a script that stopped with an error: the name of the error, for example"
					+ " TypeError. It is a standard name of JavaScript. Each other name gives Error.")
			@JsonInclude(JsonInclude.Include.NON_NULL) String error,
			@Schema(description = "Only for the code missing-value: why the run has no value. no-place (the response has"
					+ " nothing at the path of the reference), no-part (the request, the response or the start data does not"
					+ " have the part), not-executed (the run did not execute the node of the reference, for example in the"
					+ " other branch of an if), not-readable (the path reads a body that is no JSON) or no-item (an expression"
					+ " has a placeholder, and the node has no connector, or its connector has no public item with this name and"
					+ " with a value).")
			@JsonInclude(JsonInclude.Include.NON_NULL) String reason,
			@Schema(description = "Only for a failed authentication step of the connector: the ID of this step in the"
					+ " invoker.")
			@JsonInclude(JsonInclude.Include.NON_NULL) String step,
			@Schema(description = "Only for a failed request with a response: the status code of the response. With the field"
					+ " step, it is the one of the authentication step.")
			@JsonInclude(JsonInclude.Include.NON_NULL) Integer statusCode,
			@Schema(description = "Only for the code internal-error: the error ID. The application log has the cause with"
					+ " the same ID.")
			@JsonInclude(JsonInclude.Include.NON_NULL) String errorId,
			@Schema(description = "Only for the code values-missing: the names of the required items of the connector"
					+ " without a value, in the order of the invoker. The names in all reasons of the run together have"
					+ " 10,000 characters or less. After this limit, a reason has fewer names, or it does not have this"
					+ " field.")
			@JsonInclude(JsonInclude.Include.NON_EMPTY) List<String> missing) {

		static Reason of(RunError error) {
			return new Reason(error.code(), error.message(), error.alias(), error.path(), error.position(),
					error.line(), error.error(), error.reason(), error.step(), error.statusCode(), error.errorId(),
					error.missing());
		}

	}

}
