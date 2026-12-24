package io.opencelium.core.workflow.shared;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import io.opencelium.common.acl.AccessLevel;

/**
 * The read form of 1 workflow for 1 OpenCelium user.
 *
 * @param key             the workflow key
 * @param name            the workflow name
 * @param description     the description, or {@code null}
 * @param owner           the username of the owner, or {@code null} when the owner does not exist any more
 * @param access          the access level of the OpenCelium user on the workflow
 * @param settings        the settings, with only the choices of the save
 * @param appliedSettings the settings that the next run of the workflow uses
 * @param draft           the nodes, their order and the layout as JSON values, with each key and each value that core
 *                        kept
 * @param warnings        the warnings of the workflow
 * @param revision        the revision number
 */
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

	/**
	 * Without the name, the description, the owner, the 2 forms of the settings and the draft: a log line can show the text
	 * of a record.
	 */
	@Override
	public String toString() {
		return "WorkflowView[key=" + key + ", access=" + access + ", revision=" + revision + "]";
	}

}
