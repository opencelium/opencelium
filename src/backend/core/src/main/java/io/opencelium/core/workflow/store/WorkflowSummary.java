package io.opencelium.core.workflow.store;

import org.bson.Document;

import io.opencelium.common.acl.AccessRule;
import io.opencelium.core.authz.StoredAclMapping;

record WorkflowSummary(String key, String name, String nameKey, String description, AccessRule rule) {

	static String[] fields() {
		return new String[] { WorkflowDocument.NAME, WorkflowDocument.NAME_KEY, WorkflowDocument.DESCRIPTION,
				WorkflowDocument.OWNER, WorkflowDocument.ACL };
	}

	static WorkflowSummary of(Document fields) {
		return new WorkflowSummary(fields.getString(WorkflowDocument.ID), fields.getString(WorkflowDocument.NAME),
				fields.getString(WorkflowDocument.NAME_KEY), fields.getString(WorkflowDocument.DESCRIPTION),
				StoredAclMapping.toRule(fields));
	}

	/** Without the user IDs, the name and the description: a log line can show the text of a record. */
	@Override
	public String toString() {
		return "WorkflowSummary[key=" + key + "]";
	}

}
