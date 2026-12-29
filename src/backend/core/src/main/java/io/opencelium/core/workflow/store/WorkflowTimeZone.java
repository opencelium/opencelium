package io.opencelium.core.workflow.store;

import org.bson.Document;
import org.jspecify.annotations.Nullable;

import io.opencelium.common.acl.AccessRule;
import io.opencelium.core.authz.StoredAclMapping;

/// `choice` is null when the workflow has no time zone of its own.
record WorkflowTimeZone(AccessRule rule, String key, @Nullable String choice) {

	static String[] fields() {
		return new String[] { WorkflowDocument.OWNER, WorkflowDocument.ACL,
				WorkflowDocument.SETTINGS + "." + StoredSettings.TIME_ZONE };
	}

	static WorkflowTimeZone of(Document fields) {
		return new WorkflowTimeZone(StoredAclMapping.toRule(fields), fields.getString(WorkflowDocument.ID),
				fields.get(WorkflowDocument.SETTINGS) instanceof Document settings
						? settings.getString(StoredSettings.TIME_ZONE) : null);
	}

	/// Without the user IDs: a log line can show the text of a record.
	@Override
	public String toString() {
		return "WorkflowTimeZone[key=" + key + "]";
	}

}
