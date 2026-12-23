package io.opencelium.core.workflow.store;

import org.bson.Document;

import io.opencelium.common.acl.AccessRule;
import io.opencelium.core.authz.StoredAclMapping;

/**
 * The owner, the ACL entries and the revision number of a stored workflow: the few fields that core needs to examine
 * the access level of an OpenCelium user and the revision number of a change, while the draft stays in the database.
 * The text of the value shows no user ID.
 *
 * @param rule     the owner and the ACL entries of the workflow
 * @param revision the revision number of the stored workflow
 */
record WorkflowAccessRevision(AccessRule rule, long revision) {

	/** @return the names of the stored fields that {@link #of} reads */
	static String[] fields() {
		return new String[] { WorkflowDocument.OWNER, WorkflowDocument.ACL, WorkflowDocument.REVISION };
	}

	/**
	 * @param fields a document with the fields of {@link #fields()} as the database gives them back
	 * @throws IllegalStateException when a stored ACL entry is unreadable, as {@link StoredAclMapping#toRule} says
	 */
	static WorkflowAccessRevision of(Document fields) {
		return new WorkflowAccessRevision(StoredAclMapping.toRule(fields),
				fields.get(WorkflowDocument.REVISION, Number.class).longValue());
	}

	@Override
	public String toString() {
		return "WorkflowAccessRevision[revision=" + revision + "]";
	}

}
