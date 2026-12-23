package io.opencelium.core.workflow.store;

/**
 * A workflow of the list. The list shows no part of the draft. The text of the value shows no workflow name, description
 * or username, because a log line can show it.
 *
 * @param key         the workflow key
 * @param name        the workflow name
 * @param description the description, or {@code null}
 * @param owner       the current username of the owner, or {@code null} when the owner does not exist any more
 */
record WorkflowListItem(String key, String name, String description, String owner) {

	/**
	 * @param summary  the workflow in the list
	 * @param username the current username of the owner, or {@code null} when the current tenant has no user with the ID
	 *                 of the owner
	 */
	static WorkflowListItem of(WorkflowSummary summary, String username) {
		return new WorkflowListItem(summary.key(), summary.name(), summary.description(), username);
	}

	@Override
	public String toString() {
		return "WorkflowListItem[key=" + key + "]";
	}

}
