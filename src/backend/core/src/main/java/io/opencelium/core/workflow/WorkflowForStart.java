package io.opencelium.core.workflow;

import java.util.List;
import java.util.Objects;

/**
 * The last saved version of a workflow for its start: what the run record shows of it, and what the checks before the
 * run examine. Each part comes from the same read of the workflow, so a later change of the workflow does not change
 * it.
 *
 * @param workflow   the key, the name and the revision number of the workflow
 * @param ownerId    the user ID of the owner; the run uses the access levels of this OpenCelium user, whoever starts it
 * @param connectors the use of a connector by each node with one, also by a node in a block of another node; empty when
 *                   no node has a connector
 */
public record WorkflowForStart(WorkflowRevision workflow, String ownerId, List<ConnectorUse> connectors) {

	public WorkflowForStart {
		Objects.requireNonNull(workflow, "workflow");
		Objects.requireNonNull(ownerId, "ownerId");
		connectors = List.copyOf(connectors);
	}

	/** Without the user ID and the nodes: a log line can show the text of a record. */
	@Override
	public String toString() {
		return "WorkflowForStart[workflow=" + workflow + ", connectors=" + connectors.size() + "]";
	}

}
