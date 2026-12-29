package io.opencelium.core.monitoring;

import java.util.Objects;

public record WorkflowOfRun(String key, String name, Long revision) {

	public WorkflowOfRun {
		Objects.requireNonNull(key, "key");
		Objects.requireNonNull(name, "name");
	}

	/** Without the name: a log line can show the text of a record. */
	@Override
	public String toString() {
		return "WorkflowOfRun[key=" + key + ", revision=" + revision + "]";
	}

}
