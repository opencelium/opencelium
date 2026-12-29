package io.opencelium.core.workflow;

import java.util.Objects;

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
