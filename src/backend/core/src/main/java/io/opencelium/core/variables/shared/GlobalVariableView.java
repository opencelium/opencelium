package io.opencelium.core.variables.shared;

import java.util.Objects;

import io.opencelium.common.acl.AccessLevel;

/**
 * The read form of 1 global variable for 1 OpenCelium user.
 *
 * @param key         the global variable key
 * @param name        the name
 * @param value       the value, a JSON value; {@code null} for a JSON {@code null}
 * @param description the description, or {@code null}
 * @param owner       the username of the owner, or {@code null} when the owner does not exist any more
 * @param access      the access level of the OpenCelium user who reads
 * @param revision    the revision number
 */
public record GlobalVariableView(String key, String name, Object value, String description, String owner,
		AccessLevel access, long revision) {

	public GlobalVariableView {
		Objects.requireNonNull(access, "access");
	}

	/** Without the name, the value, the description and the owner: a log line can show the text of a record. */
	@Override
	public String toString() {
		return "GlobalVariableView[key=" + key + ", access=" + access + ", revision=" + revision + "]";
	}

}
