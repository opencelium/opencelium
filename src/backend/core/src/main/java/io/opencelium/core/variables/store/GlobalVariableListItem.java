package io.opencelium.core.variables.store;

import java.util.Objects;

import io.opencelium.common.acl.AccessLevel;

/**
 * A global variable of the list for the OpenCelium user who lists.
 *
 * @param key         the global variable key
 * @param name        the name
 * @param valueJson   the JSON text of the value, which is the text {@code null} for a JSON {@code null}; {@code null}
 *                    when the value is too large for a list
 * @param description the description, or {@code null}
 * @param owner       the username of the owner, or {@code null} when the owner does not exist any more
 * @param access      the access level of the OpenCelium user who lists
 */
record GlobalVariableListItem(String key, String name, String valueJson, String description, String owner,
		AccessLevel access) {

	GlobalVariableListItem {
		Objects.requireNonNull(access, "access");
	}

	/** Without the name, the value, the description and the owner: a log line can show the text of a record. */
	@Override
	public String toString() {
		return "GlobalVariableListItem[key=" + key + ", access=" + access + "]";
	}

}
