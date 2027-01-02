package io.opencelium.core.monitoring.record;

import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;

import org.jspecify.annotations.Nullable;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.mapping.Document;

import io.opencelium.common.transport.IfBranch;
import io.opencelium.core.monitoring.LoopRounds;
import io.opencelium.core.monitoring.NodeExecutions;
import io.opencelium.core.monitoring.NodeRequests;
import io.opencelium.core.monitoring.NodeState;
import io.opencelium.core.monitoring.RunError;
import io.opencelium.core.monitoring.RunNode;
import io.opencelium.core.monitoring.StartedBy;
import io.opencelium.core.monitoring.StopRequest;
import io.opencelium.core.tenant.TenantDocument;

/**
 * A run that ended only because of the time is still {@code waiting} or {@code running} here, until
 * {@link StoredRunService#findWorkflowsWithAnOpenRun} or {@link StoredRunService#hasWaitingOrOpenRun} writes its end,
 * but never while core expects it from the engine. So a query by the state needs the times and stop too.
 */
@Document(RunDocument.COLLECTION)
// Of 2 core instances that reserve 1 workflow or 1 place at the same time, the database refuses 1. The indexes are
// declared here, so that core makes them in the database of each tenant.
@CompoundIndex(name = "tenantId_reservedWorkflow_unique", def = "{ tenantId: 1, reservedWorkflow: 1 }", unique = true,
		partialFilter = "{ reservedWorkflow: { $exists: true } }")
@CompoundIndex(name = "tenantId_reservedPlace_unique", def = "{ tenantId: 1, reservedPlace: 1 }", unique = true,
		partialFilter = "{ reservedPlace: { $exists: true } }")
// Core tries a start again after a crash, and 2 core instances try it at the same time. The time comes last, so that the
// read of the newest runs of a schedule reads no older run.
@CompoundIndex(name = "tenantId_startedBySchedule_unique",
		def = "{ tenantId: 1, 'startedBySchedule.schedule': 1, 'startedBySchedule.dueAt': 1 }", unique = true,
		partialFilter = "{ 'startedBySchedule.schedule': { $exists: true } }")
@CompoundIndex(name = "tenantId_startedByWebhook_requestedAt",
		def = "{ tenantId: 1, 'startedByWebhook.webhook': 1, requestedAt: 1 }",
		partialFilter = "{ 'startedByWebhook.webhook': { $exists: true } }")
// The fields of the sort come before the last 2 fields, which only leave runs out: the search for the next run must
// read neither the ended runs nor the runs that wait for their own workflow.
@CompoundIndex(name = "tenantId_state_turnAt_requestedAt_id_workflowKey_startBefore",
		def = "{ tenantId: 1, state: 1, turnAt: 1, requestedAt: 1, _id: 1, workflowKey: 1, startBefore: 1 }")
record RunDocument(@Id String id, String tenantId, String workflowKey, String workflowName, Long workflowRevision,
		String startedByKind, @Nullable String startedByUsername, @Nullable StoredSchedule startedBySchedule,
		@Nullable StoredWebhook startedByWebhook, @Nullable String senderId, String state, Instant requestedAt,
		Instant startBefore, Instant turnAt, String reservedWorkflow, Integer reservedPlace, Instant startedAt,
		Instant signOfLife, @Nullable Instant longestDowntimeEnd, @Nullable String processId, Instant endedAt,
		StoredStop stop, @Nullable Integer restarts, Map<String, StoredNode> nodes, List<StoredError> errors)
		implements TenantDocument {

	static final String COLLECTION = "runs";

	static final String ID = "_id";

	static final String WORKFLOW_KEY = "workflowKey";

	static final String WORKFLOW_NAME = "workflowName";

	static final String WORKFLOW_REVISION = "workflowRevision";

	static final String STARTED_BY_KIND = "startedByKind";

	static final String SCHEDULE = "startedBySchedule.schedule";

	static final String DUE_AT = "startedBySchedule.dueAt";

	static final String WEBHOOK = "startedByWebhook.webhook";

	static final String SENDER_ID = "senderId";

	static final String STATE = "state";

	static final String REQUESTED_AT = "requestedAt";

	static final String START_BEFORE = "startBefore";

	static final String TURN_AT = "turnAt";

	static final String RESERVED_WORKFLOW = "reservedWorkflow";

	static final String RESERVED_PLACE = "reservedPlace";

	static final String STARTED_AT = "startedAt";

	static final String SIGN_OF_LIFE = "signOfLife";

	static final String ENDED_AT = "endedAt";

	static final String STOP = "stop";

	static final String RESTARTS = "restarts";

	static final String LONGEST_DOWNTIME_END = "longestDowntimeEnd";

	static final String PROCESS_ID = "processId";

	static final String NODES = "nodes";

	static final String ERRORS = "errors";

	/** Not {@code Map.copyOf}: it loses the order of the nodes, and it is slow when many aliases have 1 hash code. */
	RunDocument {
		nodes = nodes == null ? null : Collections.unmodifiableMap(new LinkedHashMap<>(nodes));
		errors = errors == null ? List.of() : List.copyOf(errors);
	}

	static @Nullable String usernameOf(StartedBy startedBy) {
		return switch (startedBy) {
			case StartedBy.User user -> user.username();
			case StartedBy.Schedule _, StartedBy.Webhook _ -> null;
		};
	}

	/** An unknown kind counts as a user: only a run of a known kind without a sender can get its turn without one. */
	StartedBy toStartedBy() {
		return switch (startedByKind) {
			case StartedBy.Schedule.KIND -> startedBySchedule.toStartedBy();
			case StartedBy.Webhook.KIND -> startedByWebhook.toStartedBy();
			case null, default -> StartedBy.user(startedByUsername);
		};
	}

	/** Without a name, a user ID or an error: a log line can show the text of a record. */
	@Override
	public String toString() {
		return "RunDocument[id=" + id + ", tenantId=" + tenantId + ", workflowKey=" + workflowKey
				+ ", workflowRevision=" + workflowRevision + ", state=" + state + ", requestedAt=" + requestedAt
				+ ", startBefore=" + startBefore + "]";
	}

	record StoredSchedule(String schedule, String name, Instant dueAt) {

		static @Nullable StoredSchedule of(StartedBy startedBy) {
			return switch (startedBy) {
				case StartedBy.Schedule by -> new StoredSchedule(by.schedule(), by.name(), by.dueAt());
				case StartedBy.User _, StartedBy.Webhook _ -> null;
			};
		}

		StartedBy toStartedBy() {
			return StartedBy.schedule(schedule, name, dueAt);
		}

		/** Without the name: a log line can show the text of a record. */
		@Override
		public String toString() {
			return "StoredSchedule[schedule=" + schedule + ", dueAt=" + dueAt + "]";
		}

	}

	record StoredWebhook(String webhook, String name) {

		static @Nullable StoredWebhook of(StartedBy startedBy) {
			return switch (startedBy) {
				case StartedBy.Webhook by -> new StoredWebhook(by.webhook(), by.name());
				case StartedBy.User _, StartedBy.Schedule _ -> null;
			};
		}

		StartedBy toStartedBy() {
			return StartedBy.webhook(webhook, name);
		}

		/** Without the name: a log line can show the text of a record. */
		@Override
		public String toString() {
			return "StoredWebhook[webhook=" + webhook + "]";
		}

	}

	record StoredStop(String username, Instant requestedAt) {

		static StoredStop of(StopRequest stop) {
			return new StoredStop(stop.username(), stop.requestedAt());
		}

		StopRequest toStop() {
			return new StopRequest(username, requestedAt);
		}

		/** Without the username: a log line can show the text of a record. */
		@Override
		public String toString() {
			return "StoredStop[requestedAt=" + requestedAt + "]";
		}

	}

	/**
	 * A count of 0 is not stored, because a run record can have more than 80,000 nodes. Only {@code rounds} and
	 * {@code requestsTotal} are stored also with 0, because without them the node has no list. Each component has a simple
	 * type: Spring Data takes a node whose alias is the name of a nested component for that component.
	 */
	record StoredNode(String state, Instant startedAt, Instant endedAt, Integer statusCode, String branch,
			@Nullable Long running, @Nullable Long done, @Nullable Long failed, @Nullable Long stopped,
			@Nullable Long rounds, @Nullable Long endedRounds, @Nullable Long repeats,
			@Nullable Long requestsTotal, @Nullable Long requestsDone, @Nullable Long requestsFailed) {

		static StoredNode of(RunNode node) {
			NodeExecutions executions = node.executions() == null ? NodeExecutions.NONE : node.executions();
			LoopRounds rounds = node.rounds();
			NodeRequests requests = node.requests();
			return new StoredNode(node.state().text(), node.startedAt(), node.endedAt(), node.statusCode(),
					node.branch() == null ? null : node.branch().text(), storedOf(executions.running()),
					storedOf(executions.done()), storedOf(executions.failed()), storedOf(executions.stopped()),
					rounds == null ? null : rounds.total(), rounds == null ? null : storedOf(rounds.ended()),
					storedOf(node.repeats()), requests == null ? null : requests.total(),
					requests == null ? null : storedOf(requests.done()),
					requests == null ? null : storedOf(requests.failed()));
		}

		private static @Nullable Long storedOf(long count) {
			return count == 0 ? null : count;
		}

		private static long countOf(@Nullable Long stored) {
			return stored == null ? 0 : stored;
		}

		/** The names must be the ones of the components, because a read of the run record uses those. */
		void forEachField(BiConsumer<String, Object> action) {
			action.accept("state", state);
			action.accept("startedAt", startedAt);
			action.accept("endedAt", endedAt);
			action.accept("statusCode", statusCode);
			action.accept("branch", branch);
			// Only for a node with these fields: each named field of a write needs time of the processor. A node never
			// loses its executions, its rounds, its repeats or its requests, so no old value stays.
			if (hasExecutions()) {
				action.accept("running", running);
				action.accept("done", done);
				action.accept("failed", failed);
				action.accept("stopped", stopped);
			}
			if (rounds != null) {
				action.accept("rounds", rounds);
				action.accept("endedRounds", endedRounds);
			}
			if (repeats != null) {
				action.accept("repeats", repeats);
			}
			if (requestsTotal != null) {
				action.accept("requestsTotal", requestsTotal);
				action.accept("requestsDone", requestsDone);
				action.accept("requestsFailed", requestsFailed);
			}
		}

		private boolean hasExecutions() {
			return running != null || done != null || failed != null || stopped != null;
		}

		RunNode toNode() {
			return new RunNode(NodeState.of(state)
				.orElseThrow(() -> new IllegalStateException("A stored run record has a node with an unknown state.")),
					startedAt, endedAt, statusCode, branch == null ? null : branchOf(branch),
					hasExecutions()
							? new NodeExecutions(countOf(running), countOf(done), countOf(failed), countOf(stopped)) : null,
					rounds == null ? null : new LoopRounds(rounds, countOf(endedRounds)), countOf(repeats),
					requestsTotal == null ? null
							: new NodeRequests(requestsTotal, countOf(requestsDone), countOf(requestsFailed)));
		}

		private static IfBranch branchOf(String text) {
			return IfBranch.of(text)
				.orElseThrow(() -> new IllegalStateException("A stored run record has a node with an unknown branch."));
		}

	}

	record StoredError(String code, String message, String alias, String path, Integer position, Integer line,
			String error, String reason, String step, Integer statusCode, String errorId, List<String> missing,
			List<Integer> rounds, @Nullable Integer request, @Nullable Integer element, @Nullable String cause,
			@Nullable String repair) {

		StoredError {
			missing = missing == null ? List.of() : List.copyOf(missing);
			rounds = rounds == null ? List.of() : List.copyOf(rounds);
		}

		static StoredError of(RunError error) {
			return new StoredError(error.code(), error.message(), error.alias(), error.path(), error.position(),
					error.line(), error.error(), error.reason(), error.step(), error.statusCode(), error.errorId(),
					error.missing(), error.rounds(), error.request(), error.element(), error.cause(), error.repair());
		}

		RunError toError() {
			return new RunError(code, message, alias, path, position, line, error, reason, step, statusCode, errorId,
					missing, rounds, request, element, cause, repair);
		}

	}

}
