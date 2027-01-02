package io.opencelium.core.monitoring;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.Nullable;

@JsonInclude(JsonInclude.Include.ALWAYS)
@Schema(name = "Run", description = "The run record of a run. Each field is in the body, also a field with null.")
public record RunResponse(@Schema(description = "The run ID.") String run,
		@Schema(description = "The workflow of the run.") Workflow workflow,
		@Schema(description = "The OpenCelium user, the schedule or the webhook that started the run.") Starter startedBy,
		@Schema(description = "The time of the start in ISO 8601 and in UTC, for example 2030-01-02T02:00:00Z. For an"
				+ " OpenCelium user and for a webhook, it is the time of the request. For a schedule, it can be later than"
				+ " dueAt.")
		String requestedAt,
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
		@Schema(description = "Why a run without its turn waits at the time of the read: broker-not-reachable (core has no"
				+ " connection to RabbitMQ), no-worker (no worker is online) or no-free-place (no online worker has a free"
				+ " place). The first one that applies counts. It is null for a run with its turn or with an end, and"
				+ " always without a broker connection in the settings.")
		@Nullable String waitReason,
		@Schema(description = "The time at which the engine started to execute the nodes in ISO 8601 and in UTC; null for a"
				+ " run that did not come to this time.") String startedAt,
		@Schema(description = "The end of the run in ISO 8601 and in UTC; null for a run that did not end. After a crash of"
				+ " core, it is the last time at which core wrote the run record.")
		String endedAt,
		@Schema(description = "The first stop of the run by an OpenCelium user; null for a run without a stop. A run that"
				+ " ended before the stop prevented something has another state than stopped.") Stop stop,
		@Schema(description = "How many times the run continued after the end of the process of core: 0 for a run that"
				+ " did not continue. A run continues at the next start of core on the same data directory.")
		int restarts,
		@Schema(description = "Each node of the workflow version of the run, by its alias; null until the engine"
				+ " reports the result of its examination of the workflow. During the run, the change of a node shows 2 seconds"
				+ " later or earlier, and later than this only when the database does not accept the write.")
		Map<String, Node> nodes,
		@Schema(description = "The reasons of a failed run, or the errors of a stopped run after its stop. After them,"
				+ " also for a completed run, the errors of the nodes that failed with the onError continue, in the order in"
				+ " which their executions ended. A node in a loop can have an error for each of its executions. All"
				+ " together are 100 or less, and the last errors above it are not here. Empty for a run that did not end.")
		List<Reason> errors) {

	public static RunResponse of(RunView run) {
		return new RunResponse(run.run(), Workflow.of(run.workflow()), Starter.of(run.startedBy()),
				run.requestedAt().toString(), run.startBefore().toString(), run.state().text(),
				run.waitReason() == null ? null : run.waitReason().code(), textOf(run.startedAt()),
				textOf(run.endedAt()), Stop.of(run.stop()), run.restarts(), Node.of(run.nodes()),
				run.errors().stream().map(Reason::of).toList());
	}

	private static String textOf(Instant time) {
		return time == null ? null : time.toString();
	}

	/** Without the workflow name and the usernames: Spring writes the body of a response to the log. */
	@Override
	public String toString() {
		return "RunResponse[run=" + run + ", state=" + state + "]";
	}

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

	@Schema(name = "RunStarter", description = "The start of a run by an OpenCelium user, by a schedule or by a webhook. The"
			+ " field kind names the form.", oneOf = { Sender.class, StartingSchedule.class, StartingWebhook.class })
	sealed interface Starter {

		private static Starter of(StartedBy startedBy) {
			return switch (startedBy) {
				case StartedBy.User user -> new Sender(user.kind(), user.username());
				case StartedBy.Schedule schedule -> new StartingSchedule(schedule.kind(), schedule.schedule(),
						schedule.name(), schedule.dueAt().toString());
				case StartedBy.Webhook webhook -> new StartingWebhook(webhook.kind(), webhook.webhook(), webhook.name());
			};
		}

	}

	@Schema(name = "RunSender", description = "The OpenCelium user who started a run.")
	record Sender(@Schema(description = "The kind: user, for an OpenCelium user.") String kind,
			@Schema(description = "The username of the OpenCelium user at the start of the run. It stays after a delete of"
					+ " the OpenCelium user.") String username) implements Starter {

	}

	@Schema(name = "RunSchedule", description = "The schedule that started a run.")
	record StartingSchedule(@Schema(description = "The kind: schedule, for a schedule.") String kind,
			@Schema(description = "The schedule key. It stays after a delete of the schedule.") String schedule,
			@Schema(description = "The schedule name at the start of the run.") String name,
			@Schema(description = "The time of the cron rule for this run in ISO 8601 and in UTC, for example"
					+ " 2030-01-02T01:30:00Z. A schedule starts only 1 run for each time. After a downtime of core, only 1"
					+ " run starts, and dueAt is then the last time of the schedule up to the start of this run.")
			String dueAt) implements Starter {

	}

	@Schema(name = "RunWebhook", description = "The webhook that started a run.")
	record StartingWebhook(@Schema(description = "The kind: webhook, for a webhook.") String kind,
			@Schema(description = "The webhook key. It stays after a delete of the webhook.") String webhook,
			@Schema(description = "The webhook name at the start of the run.") String name) implements Starter {

	}

	@Schema(name = "RunStop", description = "The stop of a run by an OpenCelium user.")
	record Stop(@Schema(description = "The username of the OpenCelium user at the time of the stop. It stays after a"
			+ " delete of the OpenCelium user.") String username,
			@Schema(description = "The time of the stop in ISO 8601 and in UTC, for example 2030-01-02T02:00:03Z.")
			String requestedAt) {

		private static Stop of(StopRequest stop) {
			return stop == null ? null : new Stop(stop.username(), stop.requestedAt().toString());
		}

	}

	@Schema(name = "RunNode", description = "A node of a run. It never holds a value of the run.")
	record Node(
			@Schema(description = "The state of the node: not-started (the run did not start the node), running (the node"
					+ " started and has no result yet), done (the node has its result), failed (the node has an error, and after"
					+ " the end of the run errors has it with the alias of the node) or stopped (the run stopped after the start"
					+ " of the node and before its result, for example between 2 pages of a list, during the condition of an if,"
					+ " before a script, or between a script and the request). A loop is done when each of its rounds came to the"
					+ " end of its body, and stopped when the run stopped before that. A node in a loop is running from its first"
					+ " execution to the end of each loop around it. Then it is failed when 1 of its executions or more failed,"
					+ " else stopped when 1 or more stopped, else done.")
			String state,
			@Schema(description = "Only for a node that started: the start of the node in ISO 8601 and in UTC. For a node in"
					+ " a loop, it is the start of its first execution.")
			@JsonInclude(JsonInclude.Include.NON_NULL) String startedAt,
			@Schema(description = "Only for a node that ended: the end of the node in ISO 8601 and in UTC. For a node in a"
					+ " loop, it is the end of its last execution, and the node does not have it while a loop around it is open.")
			@JsonInclude(JsonInclude.Include.NON_NULL) String endedAt,
			@Schema(description = "Only for a node outside each loop that ended with a response: the status code of the last"
					+ " response of the external system, for example 200. The response to an authentication step does not"
					+ " count. A node with split never has it.")
			@JsonInclude(JsonInclude.Include.NON_NULL) Integer statusCode,
			@Schema(description = "Only for a node with the field retry whose request went out again after a failure:"
					+ " the number of these repeats, for all pages of a list together, and for all requests of a node with"
					+ " split together. For a node in a loop, it is the sum of its ended executions. The repeat after a"
					+ " status code 401 with new authentication steps does not count.")
			@JsonInclude(JsonInclude.Include.NON_NULL) @Nullable Long repeats,
			@Schema(description = "Only for a node with split: the numbers of its requests. An incorrect node, and a node"
					+ " that stopped before it had its values, do not have them. For a node in a loop, each number is the sum"
					+ " of its ended executions.")
			@JsonInclude(JsonInclude.Include.NON_NULL) @Nullable Requests requests,
			@Schema(description = "Only for an if outside each loop whose condition gave a truth value: the branch that the"
					+ " condition selected, then for true or else for false.")
			@JsonInclude(JsonInclude.Include.NON_NULL) String branch,
			@Schema(description = "Only for a node in a loop with 1 execution or more: the number of its executions in each"
					+ " state. A node that did not start in a round, for example in the other branch of an if, has no execution"
					+ " there.")
			@JsonInclude(JsonInclude.Include.NON_NULL) @Nullable Executions executions,
			@Schema(description = "Only for a loop, from the time at which the engine knows its list: the number of its"
					+ " rounds.")
			@JsonInclude(JsonInclude.Include.NON_NULL) @Nullable Rounds rounds) {

		private static Map<String, Node> of(Map<String, RunNode> run) {
			if (run == null) {
				return null;
			}
			Map<String, Node> nodes = new LinkedHashMap<>();
			run.forEach((alias, node) -> nodes.put(alias, of(node)));
			return nodes;
		}

		private static Node of(RunNode node) {
			return new Node(node.state().text(), textOf(node.startedAt()),
					node.state() == NodeState.RUNNING ? null : textOf(node.endedAt()), node.statusCode(),
					node.repeats() == 0 ? null : node.repeats(), Requests.of(node.requests()),
					node.branch() == null ? null : node.branch().text(), Executions.of(node.executions()),
					Rounds.of(node.rounds()));
		}

	}

	@Schema(name = "RunNodeRequests", description = "The requests of a node with split.")
	record Requests(@Schema(description = "The number of the requests that the list needs, also of the ones that did not"
			+ " go out after a failure or a stop.") long total,
			@Schema(description = "The number of the requests with a successful response.") long done,
			@Schema(description = "The number of the failed requests, also of an element that is too large. It also counts"
					+ " each error that is not in the errors of the run, because these are 100 or less.") long failed) {

		private static @Nullable Requests of(@Nullable NodeRequests requests) {
			return requests == null ? null : new Requests(requests.total(), requests.done(), requests.failed());
		}

	}

	@Schema(name = "RunNodeExecutions", description = "The executions of a node in a loop. Each round executes the node 1"
			+ " time or not at all.")
	record Executions(@Schema(description = "The number of the open executions.") long running,
			@Schema(description = "The number of the executions with a result.") long done,
			@Schema(description = "The number of the executions with an error, also with the onError continue. It also counts"
					+ " each error that is not in the errors of the run, because these are 100 or less.") long failed,
			@Schema(description = "The number of the executions that ended without a result, because the run stopped.")
			long stopped) {

		private static @Nullable Executions of(@Nullable NodeExecutions executions) {
			return executions == null ? null
					: new Executions(executions.running(), executions.done(), executions.failed(), executions.stopped());
		}

	}

	@Schema(name = "RunNodeRounds", description = "The rounds of a loop. For a loop in another loop, each number is the sum"
			+ " of all its executions.")
	record Rounds(@Schema(description = "The number of the elements in the list, thus 0 for an empty list.") long total,
			@Schema(description = "The number of the rounds that came to the end of the body of the loop.") long ended) {

		private static @Nullable Rounds of(@Nullable LoopRounds rounds) {
			return rounds == null ? null : new Rounds(rounds.total(), rounds.ended());
		}

	}

	@Schema(name = "RunError", description = "An error of a run: a reason why the run failed, an error of a node that was"
			+ " open at the stop of the run, or the error of a node with the onError continue. It never holds a value of the"
			+ " workflow, of the run, of a connector or of a global variable.")
	record Reason(@Schema(description = "The code of the reason. For the full run: sender-locked (the OpenCelium user who"
			+ " started the run is locked or does not exist), owner-locked (the owner of the workflow"
			+ " is locked or does not exist), workflow-not-found (somebody deleted the workflow before the turn of the"
			+ " run), start-too-late (the run did not start before its latest start time; with a broker connection in"
			+ " the settings, the message also names the reason of the wait, in the text of waitReason, when core"
			+ " examines the run at most 1 minute after this time),"
			+ " job-message-too-large (the job message of the run or its data is above its limit),"
			+ " data-not-readable (core cannot read or"
			+ " decrypt a secret or the start data of the run), job-message-refused (the engine cannot open the job message"
			+ " of the run),"
			+ " script-not-supported (the workflow has a script, and the installation has no script engine),"
			+ " database-lost (core could"
			+ " not write the run record until 5 minutes before the end of the longest downtime of the run, so core"
			+ " stopped the run), downtime-too-long (the process of core did not run for longer than the longest"
			+ " downtime of the run, so the run did not continue), process-ended (the process of core ended after the"
			+ " turn of the run and before the run started, and core had no saved data of it; this code is also for"
			+ " each node that was open, and the external system possibly got a request of it),"
			+ " too-many-crashes (the process of core crashed as often as the setting runs.max-crashes permits while"
			+ " the run was open), saved-data-not-usable (the saved data of the run is missing, damaged or not"
			+ " readable, or core cannot write it, for example on a full disk),"
			+ " run-too-long (the run did not end in its longest run time; the message has the limit), incorrect-value (the"
			+ " Java of the engine does not know the time zone of a workflow with a script; the reason has the path of this"
			+ " setting) or internal-error"
			+ " (core has a defect at the turn of the run, the engine has a defect, or the memory is not sufficient; this"
			+ " code can also be for 1 node)."
			+ " For 1 node: connector-not-usable"
			+ " (no connector has the connector key of the node, or the owner of the workflow does not have the access"
			+ " level execute on the connector), values-missing (a required item of the"
			+ " connector has no value), global-variable-not-usable (no global variable has a name that the node uses, the"
			+ " owner of the workflow does not have the access level execute on it, or its workflow limit does not have the"
			+ " workflow; the message has the name. Or a value of the connector of the node has a reference to a global"
			+ " variable that the owner of the connector cannot use, or that breaks another rule of a reference or of the"
			+ " protection of a secret; the"
			+ " message has the name of the item, if the errors of the run have space for it, and the name of the"
			+ " global variable, if the reference is correct) or stop-script (the node is a stop script of the"
			+ " conversion of an old template file, or a field of the node has one; the run does not start before its"
			+ " repair). For 1 node, from the examination of the engine before the first request:"
			+ " incorrect-value, wrong-type, no-address or"
			+ " unknown-format (a field of the request, or an authentication step that the node needs, is incorrect, or an"
			+ " input of a script has a number with more than 1,000 digits, which gives incorrect-value);"
			+ " new-address (the connector, a secret global variable of the connector, or a secret global variable in a"
			+ " header does not accept the address of the request);"
			+ " secret-place (a secret global variable is outside a header of a raw request, or in an input of a"
			+ " script); script-syntax (the code of a script has a syntax error); script-outside-limits (the examination of"
			+ " the code of a script is above a limit, and the engine examined no more codes after it); or the code that the"
			+ " check of a workflow gives for an incorrect expression or reference: invalid-expression, expression-function,"
			+ " expression-pattern,"
			+ " expression-outside-limits, invalid-reference, reference-unknown-node, reference-not-before,"
			+ " reference-outside-loop or round-selector-count; or split-with-paging (the node has split, and its operation"
			+ " reads pages). For 1 node, during the run: status-code (the status code of"
			+ " the response is outside 2XX), timeout (the full response did not come in the time limit), no-connection"
			+ " (the engine cannot connect to the host), tls (the TLS connection failed), proxy (the engine cannot connect to"
			+ " the proxy, or the proxy refuses the request) or too-large (the response is above the size limit of the run);"
			+ " request-lost (the process of core ended while a request of the node was open, this request is not a"
			+ " GET, and the node has no try left, so core does not send it again; the external system possibly did"
			+ " the work);"
			+ " error-condition (an error condition of the invoker applies to the response, or a refusal rule of the"
			+ " invoker applies to a response with a status code in 2XX) or no-value (the response to an"
			+ " authentication step has no value for an item of the connector); too-many-pages (the list has more pages than"
			+ " the limit of the run), repeated-page (the list gives a page again) or next-address (the next URL of the list"
			+ " has another address than the first request); missing-value (a field reads a value that the run does not have)"
			+ " or above-limit (a value is above a limit of the run, or a script needs more time or more memory than a limit"
			+ " permits; for a script, the message has the setting key and the limit, or it names the process; for a result that is"
			+ " too large, it names the possible causes); wrong-result"
			+ " (the condition of an if gives another value than true or false, the items of a loop give another value than a"
			+ " list or null, or a script gives no value that JSON can have,"
			+ " for example because its code has no return); script-failed (the code of a script stopped with an error);"
			+ " secret-in-request (a field reads the headers of a"
			+ " request with a secret global variable) or secret-not-permitted (an expression uses a secret global variable in"
			+ " an operation that does not copy it); split-body-format (the node has split, and the format of the body in"
			+ " this run is not JSON); element-too-large (an element of the list of a node with split is too large for"
			+ " a request of its own, or the body of an empty list is too large); or incorrect-value, wrong-type,"
			+ " no-address, new-address or"
			+ " unknown-format, as in the examination, for a field or an input of a script with a value of the run or of the"
			+ " connector.") String code,
			@Schema(description = "The reason as a text for a person. The HTTP client reads the code, not the text. For"
					+ " stop-script, it is the fixed text of the cause.")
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
					+ " other branch of an if), no-round (the loop of the reference does not have the round, or the"
					+ " node with the field split does not have the request, for example the last one of an empty"
					+ " list), not-readable (the path reads a body that is no JSON) or no-item (an expression"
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
			@JsonInclude(JsonInclude.Include.NON_EMPTY) List<String> missing,
			@Schema(description = "Only for an error in a loop: the number of the round of each loop around the node, from"
					+ " the outer loop to the inner loop, for example [3, 1]. The first round is 0. An error in the list of an"
					+ " inner loop has only the numbers of the outer rounds. The code process-ended never has this field.")
			@JsonInclude(JsonInclude.Include.NON_EMPTY) List<Integer> round,
			@Schema(description = "Only for a failed request of a node with split: the number of the request. The first"
					+ " request is 0.")
			@JsonInclude(JsonInclude.Include.NON_NULL) @Nullable Integer request,
			@Schema(description = "Only for an error of an element of the list of a node with split: the number of the"
					+ " element in the list. The first element is 0.")
			@JsonInclude(JsonInclude.Include.NON_NULL) @Nullable Integer element,
			@Schema(description = "Only for the code stop-script: why the stop script is there. It is 1 of these causes:"
					+ " credential, refused, xml-response, xml-request, global-variable-write, other-language,"
					+ " unknown-source, unknown-round, two-lists, dates, condition, list, code, jump, webhook-step,"
					+ " unknown-step or other.")
			@JsonInclude(JsonInclude.Include.NON_NULL) @Nullable String cause,
			@Schema(description = "Only for the code stop-script: the fixed text of the cause that says how to repair the"
					+ " part.")
			@JsonInclude(JsonInclude.Include.NON_NULL) @Nullable String repair) {

		static Reason of(RunError error) {
			return new Reason(error.code(), error.message(), error.alias(), error.path(), error.position(),
					error.line(), error.error(), error.reason(), error.step(), error.statusCode(), error.errorId(),
					error.missing(), error.rounds(), error.request(), error.element(), error.cause(), error.repair());
		}

	}

}
