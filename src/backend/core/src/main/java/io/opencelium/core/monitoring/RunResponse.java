package io.opencelium.core.monitoring;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;

import io.opencelium.core.workflow.WorkflowRevision;

/**
 * The JSON form of a run record, as the body of a response. The start of a workflow and the read of a run record give the
 * same form. Each field is in the body, also a field with {@code null}. Each time is in ISO 8601 and in UTC.
 *
 * @param run         the run ID
 * @param workflow    the workflow of the run
 * @param startedBy   who started the run
 * @param requestedAt the time of the request, for example {@code 2030-01-02T02:00:00Z}
 * @param startBefore the latest start time
 * @param state       the state: {@code waiting} or {@code failed}
 * @param startedAt   the time at which the engine started to execute the nodes, or {@code null}
 * @param endedAt     the end of the run, or {@code null}
 * @param nodes       the state of each node by its alias, or {@code null}
 * @param errors      the reasons of a failed run
 */
@JsonInclude(JsonInclude.Include.ALWAYS)
@Schema(name = "Run", description = "The run record of a run. Each field is in the body, also a field with null.")
public record RunResponse(@Schema(description = "The run ID.") String run,
		@Schema(description = "The workflow of the run, as it was at the start.") Workflow workflow,
		@Schema(description = "Who started the run.") Sender startedBy,
		@Schema(description = "The time of the request that started the run in ISO 8601 and in UTC, for example"
				+ " 2030-01-02T02:00:00Z.") String requestedAt,
		@Schema(description = "The latest start time in ISO 8601 and in UTC. A run that waits at this time is failed. The"
				+ " setting runs.max-wait-minutes at the time of the start gives the length of the wait.")
		String startBefore,
		@Schema(description = "The state of the run: waiting (the run did not start yet) or failed (the run ended with an"
				+ " error, and core does not start it again).") String state,
		@Schema(description = "The time at which the engine started to execute the nodes in ISO 8601 and in UTC; null for a"
				+ " run that did not come to this time.") String startedAt,
		@Schema(description = "The end of the run in ISO 8601 and in UTC; null for a run that waits.") String endedAt,
		@Schema(description = "Each node of the workflow version of the run, by its alias; null until the engine"
				+ " reports the result of its examination of the workflow.") Map<String, Node> nodes,
		@Schema(description = "The reasons of a failed run, 100 or less; empty for a run that waits.")
		List<Reason> errors) {

	public static RunResponse of(RunView run) {
		return new RunResponse(run.run(), Workflow.of(run.workflow()),
				new Sender(run.startedBy().kind(), run.startedBy().username()), run.requestedAt().toString(),
				run.startBefore().toString(), run.state().text(), textOf(run.startedAt()), textOf(run.endedAt()),
				Node.of(run.nodes()), run.errors().stream().map(Reason::of).toList());
	}

	private static String textOf(Instant time) {
		return time == null ? null : time.toString();
	}

	/** Without the workflow name and the username: Spring writes the body of a response to the log. */
	@Override
	public String toString() {
		return "RunResponse[run=" + run + ", state=" + state + "]";
	}

	/**
	 * @param key      the workflow key
	 * @param name     the workflow name at the start
	 * @param revision the revision number of the workflow at the start
	 */
	@Schema(name = "RunWorkflow", description = "The workflow of a run. A later change of the workflow does not change"
			+ " these fields.")
	record Workflow(@Schema(description = "The workflow key.") String key,
			@Schema(description = "The workflow name at the start of the run.") String name,
			@Schema(description = "The revision number of the last saved version at the start, which the run uses.")
			long revision) {

		static Workflow of(WorkflowRevision workflow) {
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

	/** @param state the state of the node */
	@Schema(name = "RunNode", description = "A node of a run.")
	record Node(@Schema(description = "The state of the node: not-started (the run did not start the node).")
	String state) {

		private static Map<String, Node> of(Map<String, NodeState> states) {
			if (states == null) {
				return null;
			}
			Map<String, Node> nodes = new LinkedHashMap<>();
			states.forEach((alias, state) -> nodes.put(alias, new Node(state.text())));
			return nodes;
		}

	}

	/**
	 * @param code     the code of the reason
	 * @param message  the reason as a text
	 * @param alias    the alias of the node; not in the JSON form for a reason for the full run
	 * @param path     the JSON Pointer of the part of the node; not in the JSON form for a reason for the full run
	 * @param position the index in the text of an expression; not in the JSON form for each other reason
	 * @param missing  the names of required items without a value; not in the JSON form when there is no name
	 */
	@Schema(name = "RunError", description = "A reason why a run failed. It never holds a value of the workflow, of a"
			+ " connector or of a global variable.")
	record Reason(@Schema(description = "The code of the reason. For the full run: owner-locked (the owner of the workflow"
			+ " is locked or does not exist), start-too-late (the run did not start before its latest start time),"
			+ " job-message-too-large (the job message of the run or its data is above its limit), too-many-waiting (the job"
			+ " messages of all waiting runs together are above their limit), transport-not-available (the settings have a"
			+ " broker connection, and core cannot give the run to the broker), data-not-readable (core cannot read or"
			+ " decrypt a secret of the run) or job-message-refused (the engine cannot open the job message of the run)."
			+ " For 1 node: connector-not-usable"
			+ " (no connector has the connector key of the node, or the owner of the workflow does not have the access"
			+ " level execute on the connector), values-missing (a required item of the"
			+ " connector has no value) or global-variable-not-usable (no global variable has a name that the node uses, the"
			+ " owner of the workflow does not have the access level execute on it, or its workflow limit does not have the"
			+ " workflow; the message has the name). For 1 node, from the examination of the engine before the first request:"
			+ " loop-not-supported (the engine cannot execute a loop); incorrect-value, wrong-type, no-address or"
			+ " unknown-format (a field of the request is incorrect); or the code that the check of a workflow gives for"
			+ " an incorrect expression or reference: invalid-expression, expression-function, expression-pattern,"
			+ " expression-outside-limits, invalid-reference, reference-unknown-node, reference-not-before,"
			+ " reference-outside-loop or round-selector-count.") String code,
			@Schema(description = "The reason as a text for a person. The HTTP client reads the code, not the text.")
			String message,
			@Schema(description = "Only for a reason at a node: the alias of the node.")
			@JsonInclude(JsonInclude.Include.NON_NULL) String alias,
			@Schema(description = "Only for a reason at a node: the JSON Pointer (RFC 6901) of the part of the node in the"
					+ " body of the workflow, for example /draft/nodes/createCI_1/connector. For a part whose path is very"
					+ " long, it is the path of the node.")
			@JsonInclude(JsonInclude.Include.NON_NULL) String path,
			@Schema(description = "Only for a reason at an incorrect expression: the index of the incorrect character in the"
					+ " text of the expression, from 0. A character is 1 UTF-16 unit.")
			@JsonInclude(JsonInclude.Include.NON_NULL) Integer position,
			@Schema(description = "Only for the code values-missing: the names of the required items of the connector"
					+ " without a value, in the order of the invoker. The names in all reasons of the run together have"
					+ " 10,000 characters or less. After this limit, a reason has fewer names, or it does not have this"
					+ " field.")
			@JsonInclude(JsonInclude.Include.NON_EMPTY) List<String> missing) {

		static Reason of(RunError error) {
			return new Reason(error.code(), error.message(), error.alias(), error.path(), error.position(),
					error.missing());
		}

	}

}
