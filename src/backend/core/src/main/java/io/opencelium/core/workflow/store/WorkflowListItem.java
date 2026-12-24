package io.opencelium.core.workflow.store;

import java.util.Objects;

import io.opencelium.common.acl.AccessLevel;

/**
 * A workflow of the list for the OpenCelium user who lists. The list shows no settings and no part of the draft. The text
 * of the value shows no workflow name, description or username, because a log line can show it.
 *
 * @param key         the workflow key
 * @param name        the workflow name
 * @param description the description, or {@code null}
 * @param owner       the current username of the owner, or {@code null} when the owner does not exist any more
 * @param access      the access level of the OpenCelium user who lists
 */
record WorkflowListItem(String key, String name, String description, String owner, AccessLevel access) {

	WorkflowListItem {
		Objects.requireNonNull(access, "access");
	}

	/**
	 * @param summary  the workflow in the list
	 * @param username the current username of the owner, or {@code null} when the current tenant has no user with the ID
	 *                 of the owner
	 * @param level    the access level of the OpenCelium user who lists on the workflow
	 */
	static WorkflowListItem of(WorkflowSummary summary, String username, AccessLevel level) {
		return new WorkflowListItem(summary.key(), summary.name(), summary.description(), username, level);
	}

	@Override
	public String toString() {
		return "WorkflowListItem[key=" + key + ", access=" + access + "]";
	}

}
