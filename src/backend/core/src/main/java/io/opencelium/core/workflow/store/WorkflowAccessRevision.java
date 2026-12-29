package io.opencelium.core.workflow.store;

import org.bson.Document;

import io.opencelium.common.acl.AccessRule;
import io.opencelium.core.authz.StoredAclMapping;

record WorkflowAccessRevision(AccessRule rule, long revision) {

	static String[] fields() {
		return new String[] { WorkflowDocument.OWNER, WorkflowDocument.ACL, WorkflowDocument.REVISION };
	}

	static WorkflowAccessRevision of(Document fields) {
		return new WorkflowAccessRevision(StoredAclMapping.toRule(fields),
				fields.get(WorkflowDocument.REVISION, Number.class).longValue());
	}

	/** Without the user IDs: a log line can show the text of a record. */
	@Override
	public String toString() {
		return "WorkflowAccessRevision[revision=" + revision + "]";
	}

}
