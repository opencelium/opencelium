package io.opencelium.core.workflow;

import java.util.Objects;

import io.opencelium.common.acl.AccessLevel;

/// `timeZone` can be an offset such as `GMT+01:00`, or a zone name that this Java does not know. `access` is the access
/// level of the sender of the request.
public record WorkflowForTrigger(String key, String name, String timeZone, AccessLevel access) {

	public WorkflowForTrigger {
		Objects.requireNonNull(key, "key");
		Objects.requireNonNull(name, "name");
		Objects.requireNonNull(timeZone, "timeZone");
		Objects.requireNonNull(access, "access");
	}

	/// Without the name: a log line can show the text of a record.
	@Override
	public String toString() {
		return "WorkflowForTrigger[key=" + key + ", timeZone=" + timeZone + ", access=" + access + "]";
	}

}
