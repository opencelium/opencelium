package io.opencelium.core.workflow.store;

import org.bson.Document;

import io.opencelium.common.acl.AccessRule;
import io.opencelium.core.authz.StoredAclMapping;

/**
 * The fields of a stored workflow that the list needs: a read of these few fields gives them, so that the nodes, the
 * order and the layout stay in the database. The owner and the ACL entries are there for the access level of the reader,
 * and the name key is there for the order of the list. The text of the value shows no workflow name and no description,
 * because a log line can show it.
 *
 * @param key         the workflow key
 * @param name        the workflow name
 * @param nameKey     the workflow name in lower case, the form that gives the order of the list
 * @param description the description, or {@code null}
 * @param rule        the ID of the OpenCelium user who owns the workflow, and the ACL entries of the workflow
 */
record WorkflowSummary(String key, String name, String nameKey, String description, AccessRule rule) {

	/** @return the names of the stored fields that {@link #of} reads */
	static String[] fields() {
		return new String[] { WorkflowDocument.NAME, WorkflowDocument.NAME_KEY, WorkflowDocument.DESCRIPTION,
				WorkflowDocument.OWNER, WorkflowDocument.ACL };
	}

	/**
	 * @param fields a document with the fields of {@link #fields()} as the database gives them back, and the workflow
	 *               key
	 * @throws IllegalStateException when a stored ACL entry is unreadable, as {@link StoredAclMapping#toRule} says
	 */
	static WorkflowSummary of(Document fields) {
		return new WorkflowSummary(fields.getString(WorkflowDocument.ID), fields.getString(WorkflowDocument.NAME),
				fields.getString(WorkflowDocument.NAME_KEY), fields.getString(WorkflowDocument.DESCRIPTION),
				StoredAclMapping.toRule(fields));
	}

	@Override
	public String toString() {
		return "WorkflowSummary[key=" + key + "]";
	}

}
