package io.opencelium.core.monitoring;

import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.mapping.Document;

import io.opencelium.common.transport.IfBranch;
import io.opencelium.core.tenant.TenantDocument;

/**
 * The run record of 1 run, a tenant document of the tenant of its workflow. It holds the name and the revision number of
 * the workflow version that the run uses, and the username of the sender as it was at the start. So it stays correct after
 * a change of the workflow and after a delete of the OpenCelium user. The same applies to the username of a stop. The
 * errors stay as they were too, with their messages.
 * <p>
 * The collection has 3 indexes. 2 of them are unique and hold only the run records with a reservation: of their workflow, or
 * of a numbered place of their tenant. So the database refuses a second reservation of the same workflow or of the same
 * place, whichever core instance writes it. The other one serves each query for the runs that wait or are open. It has the
 * sequence of the waiting runs, and then the 2 fields that leave runs out. So the search for the next run reads neither the
 * ended runs nor the runs that wait for their own workflow.
 *
 * @param id                the run ID: a random value that does not change and gives no access
 * @param workflowKey       the workflow key; the access level on this workflow decides who reads the run record
 * @param workflowName      the workflow name at the start, and from the turn on, the one of the version that the run uses
 * @param workflowRevision  the revision number of the version that the run uses; {@code null} until core reads the
 *                          workflow at the turn of the run
 * @param startedByKind     the kind of the sender
 * @param startedByUsername the username of the sender at the start
 * @param senderId          the user ID of the sender, for the checks at the turn. The turn removes it, and so does a stop
 *                          before the turn and the write of the end of a run that passed its latest start time without a
 *                          turn. {@code null} also in a run record of a version without a turn. No response shows it.
 * @param state             the text of the {@link RunState}. A run without a turn keeps {@code waiting} for some time after
 *                          its latest start time, and a run keeps {@code waiting} or {@code running} for some time after
 *                          the loss of its process: the time gives the state then, until
 *                          {@link RunService#findWorkflowsWithAnOpenRun} writes it.
 * @param requestedAt       the time of the request that started the run
 * @param startBefore       the latest start time of the run
 * @param turnAt            the time at which the run got its turn; {@code null} for a run without one. No response shows it.
 * @param reservedWorkflow  the workflow key while the run is the only one of its workflow that can be open: the start or the
 *                          turn writes it, and the write of the end removes it; {@code null} for each other run. No response
 *                          shows it.
 * @param reservedPlace     the number of the place that the run uses of the open runs that its tenant can have, from 1 on:
 *                          the turn writes it, and the write of the end removes it; {@code null} for each other run, also
 *                          for each run of a tenant without a limit. No response shows it.
 * @param startedAt         the time at which the engine started to execute the order of the workflow; {@code null} for a
 *                          run that did not come to it
 * @param signOfLife        the last time at which the process with the run wrote that it has the run, at first the time of
 *                          the turn; {@code null} for a run without a turn, and for a started run of a version without signs
 *                          of life
 * @param endedAt           the end of a run with an end state: the time of the failure for a run that failed at its turn, the
 *                          time of the stop for a run that was stopped before its turn, and the time of the report of the
 *                          engine for each other run; {@code null} for a run without an end
 * @param stop              the first stop by an OpenCelium user; {@code null} for a run without one. After the turn, it is
 *                          no state: the engine decides later if the run ends because of it.
 * @param nodes             each node by its alias, in the sequence of its workflow; {@code null} until the engine reports
 *                          the result of its examination of the workflow. A run with the state {@code running} has the
 *                          states of the last write, which comes a short time after a change. An alias has only letters,
 *                          digits, {@code _} and {@code -}, so it is a correct field name of the database.
 * @param errors            the reasons of a run with the state {@code failed}, and the errors after the stop of a run with
 *                          the state {@code stopped}. After them, for each end state, the errors of the nodes whose failure
 *                          did not stop the run. Empty for a run without an end, and for a stored run record without this
 *                          field.
 */
@Document(RunDocument.COLLECTION)
@CompoundIndex(name = "tenantId_reservedWorkflow_unique", def = "{ tenantId: 1, reservedWorkflow: 1 }", unique = true,
		partialFilter = "{ reservedWorkflow: { $exists: true } }")
@CompoundIndex(name = "tenantId_reservedPlace_unique", def = "{ tenantId: 1, reservedPlace: 1 }", unique = true,
		partialFilter = "{ reservedPlace: { $exists: true } }")
@CompoundIndex(name = "tenantId_state_turnAt_requestedAt_id_workflowKey_startBefore",
		def = "{ tenantId: 1, state: 1, turnAt: 1, requestedAt: 1, _id: 1, workflowKey: 1, startBefore: 1 }")
record RunDocument(@Id String id, String tenantId, String workflowKey, String workflowName, Long workflowRevision,
		String startedByKind, String startedByUsername, String senderId, String state, Instant requestedAt,
		Instant startBefore, Instant turnAt, String reservedWorkflow, Integer reservedPlace, Instant startedAt,
		Instant signOfLife, Instant endedAt, StoredStop stop, Map<String, StoredNode> nodes, List<StoredError> errors)
		implements TenantDocument {

	static final String COLLECTION = "runs";

	static final String ID = "_id";

	static final String WORKFLOW_KEY = "workflowKey";

	static final String WORKFLOW_NAME = "workflowName";

	static final String WORKFLOW_REVISION = "workflowRevision";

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

	static final String NODES = "nodes";

	static final String ERRORS = "errors";

	/** The copy of the nodes keeps their order, and it stays fast when many aliases have 1 hash code. */
	RunDocument {
		nodes = nodes == null ? null : Collections.unmodifiableMap(new LinkedHashMap<>(nodes));
		errors = errors == null ? List.of() : List.copyOf(errors);
	}

	/** Without the workflow name, the 2 usernames, the user ID and the errors: a log line can show the text of a record. */
	@Override
	public String toString() {
		return "RunDocument[id=" + id + ", tenantId=" + tenantId + ", workflowKey=" + workflowKey
				+ ", workflowRevision=" + workflowRevision + ", state=" + state + ", requestedAt=" + requestedAt
				+ ", startBefore=" + startBefore + "]";
	}

	/**
	 * The stop of the run. The components have the names of the stored fields.
	 *
	 * @param username    the username at the time of the stop, as in {@link StopRequest}
	 * @param requestedAt the time of the stop
	 */
	record StoredStop(String username, Instant requestedAt) {

		static StoredStop of(StopRequest stop) {
			return new StoredStop(stop.username(), stop.requestedAt());
		}

		StopRequest toStop() {
			return new StopRequest(username, requestedAt);
		}

		/** Without the username, as in {@link StopRequest}. */
		@Override
		public String toString() {
			return "StoredStop[requestedAt=" + requestedAt + "]";
		}

	}

	/**
	 * 1 node of the run. The components have the names of the stored fields, and a field with {@code null} is not in the
	 * database.
	 *
	 * @param state      the text of the {@link NodeState}
	 * @param startedAt  the start of the node, as in {@link RunNode}
	 * @param endedAt    the end of the node, as in {@link RunNode}
	 * @param statusCode the status code of the last response of the node, as in {@link RunNode}
	 * @param branch     the text of the {@link IfBranch}, as in {@link RunNode}
	 */
	record StoredNode(String state, Instant startedAt, Instant endedAt, Integer statusCode, String branch) {

		static StoredNode of(RunNode node) {
			return new StoredNode(node.state().text(), node.startedAt(), node.endedAt(), node.statusCode(),
					node.branch() == null ? null : node.branch().text());
		}

		/** Gives each field with its stored name to the action, a field without a value with {@code null}. */
		void forEachField(BiConsumer<String, Object> action) {
			action.accept("state", state);
			action.accept("startedAt", startedAt);
			action.accept("endedAt", endedAt);
			action.accept("statusCode", statusCode);
			action.accept("branch", branch);
		}

		/** @throws IllegalStateException when no {@link NodeState} or no {@link IfBranch} has the stored text */
		RunNode toNode() {
			return new RunNode(NodeState.of(state)
				.orElseThrow(() -> new IllegalStateException("A stored run record has a node with an unknown state.")),
					startedAt, endedAt, statusCode, branch == null ? null : branchOf(branch));
		}

		private static IfBranch branchOf(String text) {
			return IfBranch.of(text)
				.orElseThrow(() -> new IllegalStateException("A stored run record has a node with an unknown branch."));
		}

	}

	/**
	 * 1 error of a failed or a stopped run. The components have the names of the stored fields.
	 *
	 * @param code       the code of the reason
	 * @param message    the reason as a text for a person
	 * @param alias      the alias of the node; {@code null} for a reason for the full run
	 * @param path       the JSON Pointer of the part of the node or of the setting of the workflow, as in {@link RunError};
	 *                   {@code null} for each other reason
	 * @param position   the index in the text of an expression, as in {@link RunError}; {@code null} for each other reason
	 * @param line       the number of the line in the code of a script, as in {@link RunError}; {@code null} for each other
	 *                   reason
	 * @param error      the name of the error that stopped a script, as in {@link RunError}; {@code null} for each other
	 *                   reason
	 * @param reason     why the run has no value for a field, as in {@link RunError}; {@code null} for each other reason
	 * @param step       the ID of the authentication step that failed, as in {@link RunError}; {@code null} for each other
	 *                   reason
	 * @param statusCode the status code of the response to a failed request, as in {@link RunError}; {@code null} for each
	 *                   other reason
	 * @param errorId    the ID of an internal error of the engine, as in {@link RunError}; {@code null} for each other
	 *                   reason
	 * @param missing    the names of required items without a value, as in {@link RunError}; empty for each reason without
	 *                   such a name
	 */
	record StoredError(String code, String message, String alias, String path, Integer position, Integer line,
			String error, String reason, String step, Integer statusCode, String errorId, List<String> missing) {

		StoredError {
			missing = missing == null ? List.of() : List.copyOf(missing);
		}

		static StoredError of(RunError error) {
			return new StoredError(error.code(), error.message(), error.alias(), error.path(), error.position(),
					error.line(), error.error(), error.reason(), error.step(), error.statusCode(), error.errorId(),
					error.missing());
		}

		RunError toError() {
			return new RunError(code, message, alias, path, position, line, error, reason, step, statusCode, errorId,
					missing);
		}

	}

}
