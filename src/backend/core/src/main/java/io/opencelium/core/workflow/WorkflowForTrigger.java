package io.opencelium.core.workflow;

import java.util.Objects;

/// `timeZone` can be an offset such as `GMT+01:00`, or a zone name that this Java does not know.
public record WorkflowForTrigger(String key, String timeZone) {

	public WorkflowForTrigger {
		Objects.requireNonNull(key, "key");
		Objects.requireNonNull(timeZone, "timeZone");
	}

}
