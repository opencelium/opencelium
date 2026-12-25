package io.opencelium.core.monitoring;

import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import io.opencelium.core.tenant.TenantDocument;

/**
 * The run record of 1 run, a tenant document of the tenant of its workflow. It holds the name and the revision number of
 * the workflow and the username of the sender as they were at the start, so it stays correct after a change of the
 * workflow and after a delete of the OpenCelium user. The errors stay as they were too, with their messages.
 *
 * @param id                the run ID: a random value that does not change and gives no access
 * @param workflowKey       the workflow key; the access level on this workflow decides who reads the run record
 * @param workflowName      the workflow name at the start
 * @param workflowRevision  the revision number of the workflow at the start
 * @param startedByKind     the kind of the sender
 * @param startedByUsername the username of the sender at the start
 * @param state             the text of the {@link RunState}. A run that waits keeps {@code waiting} also after its latest
 *                          start time: the time gives the state then, and not a write.
 * @param requestedAt       the time of the request that started the run
 * @param startBefore       the latest start time of the run
 * @param startedAt         the time at which the engine started to execute the order of the workflow; {@code null} for a
 *                          run that did not come to it
 * @param endedAt           the end of a run with the state {@code failed}: the time of the request for a run that failed at
 *                          the checks, and the time of the report of the engine for a run whose job message or workflow the
 *                          engine refused; {@code null} for a run that waits
 * @param nodes             the state of each node by its alias, in the sequence of its workflow; {@code null} until the
 *                          engine reports the result of its examination of the workflow. An alias has only letters,
 *                          digits, {@code _} and {@code -}, so it is a correct field name of the database.
 * @param errors            the reasons of a run with the state {@code failed}; empty for a run that waits, and for a
 *                          stored run record without this field
 */
@Document(RunDocument.COLLECTION)
record RunDocument(@Id String id, String tenantId, String workflowKey, String workflowName, long workflowRevision,
		String startedByKind, String startedByUsername, String state, Instant requestedAt, Instant startBefore,
		Instant startedAt, Instant endedAt, Map<String, StoredNode> nodes,
		List<StoredError> errors) implements TenantDocument {

	static final String COLLECTION = "runs";

	static final String ID = "_id";

	static final String STATE = "state";

	static final String START_BEFORE = "startBefore";

	static final String ENDED_AT = "endedAt";

	static final String NODES = "nodes";

	static final String ERRORS = "errors";

	/** The copy of the nodes keeps their order, and it stays fast when many aliases have 1 hash code. */
	RunDocument {
		nodes = nodes == null ? null : Collections.unmodifiableMap(new LinkedHashMap<>(nodes));
		errors = errors == null ? List.of() : List.copyOf(errors);
	}

	/** Without the workflow name, the username and the errors: a log line can show the text of a record. */
	@Override
	public String toString() {
		return "RunDocument[id=" + id + ", tenantId=" + tenantId + ", workflowKey=" + workflowKey
				+ ", workflowRevision=" + workflowRevision + ", state=" + state + ", requestedAt=" + requestedAt
				+ ", startBefore=" + startBefore + "]";
	}

	/**
	 * 1 node of the run.
	 *
	 * @param state the text of the {@link NodeState}
	 */
	record StoredNode(String state) {

	}

	/**
	 * 1 reason of a failed run. The components have the names of the stored fields.
	 *
	 * @param code     the code of the reason
	 * @param message  the reason as a text for a person
	 * @param alias    the alias of the node; {@code null} for a reason for the full run
	 * @param path     the JSON Pointer of the part of the node; {@code null} for a reason for the full run
	 * @param position the index in the text of an expression, as in {@link RunError}; {@code null} for each other reason
	 * @param missing  the names of required items without a value, as in {@link RunError}; empty for each reason without
	 *                 such a name
	 */
	record StoredError(String code, String message, String alias, String path, Integer position,
			List<String> missing) {

		StoredError {
			missing = missing == null ? List.of() : List.copyOf(missing);
		}

		static StoredError of(RunError error) {
			return new StoredError(error.code(), error.message(), error.alias(), error.path(), error.position(),
					error.missing());
		}

		RunError toError() {
			return new RunError(code, message, alias, path, position, missing);
		}

	}

}
