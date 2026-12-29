package io.opencelium.core.workflow.shared;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import io.opencelium.common.acl.AccessLevel;

public record WorkflowView(String key, String name, String description, String owner, AccessLevel access,
		WorkflowSettings settings, AppliedSettings appliedSettings, Map<String, Object> draft,
		List<CheckResponse.Entry> warnings, long revision) {

	public WorkflowView {
		Objects.requireNonNull(access, "access");
		Objects.requireNonNull(settings, "settings");
		Objects.requireNonNull(appliedSettings, "appliedSettings");
		draft = Collections.unmodifiableMap(new LinkedHashMap<>(draft));
		warnings = List.copyOf(warnings);
	}

	/** Without a value of the workflow: a log line can show the text of a record. */
	@Override
	public String toString() {
		return "WorkflowView[key=" + key + ", access=" + access + ", revision=" + revision + "]";
	}

}
