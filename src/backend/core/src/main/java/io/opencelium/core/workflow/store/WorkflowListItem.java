package io.opencelium.core.workflow.store;

import java.util.Objects;

import io.opencelium.common.acl.AccessLevel;

record WorkflowListItem(String key, String name, String description, String owner, AccessLevel access) {

	WorkflowListItem {
		Objects.requireNonNull(access, "access");
	}

	static WorkflowListItem of(WorkflowSummary summary, String username, AccessLevel level) {
		return new WorkflowListItem(summary.key(), summary.name(), summary.description(), username, level);
	}

	/** Without the name, the description and the username: a log line can show the text of a record. */
	@Override
	public String toString() {
		return "WorkflowListItem[key=" + key + ", access=" + access + "]";
	}

}
