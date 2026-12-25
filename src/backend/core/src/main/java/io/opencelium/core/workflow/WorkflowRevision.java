package io.opencelium.core.workflow;

import java.util.Objects;

/**
 * 1 saved version of a workflow: the last one for a start, and the one of the start for a run record.
 *
 * @param key      the workflow key
 * @param name     the workflow name of this version
 * @param revision the revision number of this version
 */
public record WorkflowRevision(String key, String name, long revision) {

	public WorkflowRevision {
		Objects.requireNonNull(key, "key");
		Objects.requireNonNull(name, "name");
	}

	/** Without the name: a log line can show the text of a record. */
	@Override
	public String toString() {
		return "WorkflowRevision[key=" + key + ", revision=" + revision + "]";
	}

}
