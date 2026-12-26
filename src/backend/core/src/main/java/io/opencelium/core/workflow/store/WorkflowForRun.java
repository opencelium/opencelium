package io.opencelium.core.workflow.store;

import org.bson.Document;

import io.opencelium.common.acl.AccessRule;
import io.opencelium.core.authz.StoredAclMapping;
import io.opencelium.core.workflow.WorkflowRevision;

/**
 * The fields of a stored workflow that the start of a run, its stop and the read of its run record need, while the draft
 * stays in the database. The text of the value shows no user ID and no workflow name.
 *
 * @param rule     the owner and the ACL entries of the workflow, for the access level of the OpenCelium user
 * @param workflow the key, the name and the revision number of the workflow
 */
record WorkflowForRun(AccessRule rule, WorkflowRevision workflow) {

	/** @return the names of the stored fields that {@link #of} reads */
	static String[] fields() {
		return new String[] { WorkflowDocument.OWNER, WorkflowDocument.ACL, WorkflowDocument.NAME,
				WorkflowDocument.REVISION };
	}

	/**
	 * @param fields a document with the fields of {@link #fields()} as the database gives them back, and the workflow
	 *               key
	 * @throws IllegalStateException when a stored ACL entry is unreadable, as {@link StoredAclMapping#toRule} says
	 */
	static WorkflowForRun of(Document fields) {
		return new WorkflowForRun(StoredAclMapping.toRule(fields),
				new WorkflowRevision(fields.getString(WorkflowDocument.ID), fields.getString(WorkflowDocument.NAME),
						fields.get(WorkflowDocument.REVISION, Number.class).longValue()));
	}

	@Override
	public String toString() {
		return "WorkflowForRun[workflow=" + workflow + "]";
	}

}
