package io.opencelium.core.workflow.store;

import org.bson.Document;
import org.jspecify.annotations.Nullable;

import io.opencelium.common.acl.AccessRule;
import io.opencelium.core.authz.StoredAclMapping;

/// `timeZoneChoice` is null when the workflow has no time zone of its own.
record WorkflowTriggerFacts(AccessRule rule, String key, String name, @Nullable String timeZoneChoice) {

	static String[] fields() {
		return new String[] { WorkflowDocument.OWNER, WorkflowDocument.ACL, WorkflowDocument.NAME,
				WorkflowDocument.SETTINGS + "." + StoredSettings.TIME_ZONE };
	}

	static WorkflowTriggerFacts of(Document fields) {
		return new WorkflowTriggerFacts(StoredAclMapping.toRule(fields), fields.getString(WorkflowDocument.ID),
				fields.getString(WorkflowDocument.NAME),
				fields.get(WorkflowDocument.SETTINGS) instanceof Document settings
						? settings.getString(StoredSettings.TIME_ZONE) : null);
	}

	/// Without the user IDs and the name: a log line can show the text of a record.
	@Override
	public String toString() {
		return "WorkflowTriggerFacts[key=" + key + "]";
	}

}
