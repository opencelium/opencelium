package io.opencelium.core.monitoring;

import java.util.Objects;

/**
 * The workflow of a run as its run record shows it. A later change of the workflow does not change it.
 *
 * @param key      the workflow key
 * @param name     the workflow name at the start of the run, and from the turn of the run on, the one of the version that
 *                 the run uses
 * @param revision the revision number of the version that the run uses; {@code null} for a run without a turn, because core
 *                 selects the version at the turn
 */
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
