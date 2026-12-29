package io.opencelium.core.workflow.store;

import org.bson.Document;

import io.opencelium.common.acl.AccessRule;
import io.opencelium.core.authz.StoredAclMapping;
import io.opencelium.core.workflow.WorkflowRevision;

record WorkflowForRun(AccessRule rule, WorkflowRevision workflow) {

	static String[] fields() {
		return new String[] { WorkflowDocument.OWNER, WorkflowDocument.ACL, WorkflowDocument.NAME,
				WorkflowDocument.REVISION };
	}

	static WorkflowForRun of(Document fields) {
		return new WorkflowForRun(StoredAclMapping.toRule(fields),
				new WorkflowRevision(fields.getString(WorkflowDocument.ID), fields.getString(WorkflowDocument.NAME),
						fields.get(WorkflowDocument.REVISION, Number.class).longValue()));
	}

	/** Without the user IDs and the name: a log line can show the text of a record. */
	@Override
	public String toString() {
		return "WorkflowForRun[workflow=" + workflow + "]";
	}

}
