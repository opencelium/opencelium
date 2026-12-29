package io.opencelium.core.variables.store;

import java.util.List;
import java.util.Objects;

import io.opencelium.common.acl.AccessLevel;

/**
 * {@code valueJson} is {@code null} when the value is too large for a list. A JSON {@code null} is the text
 * {@code null}.
 */
record GlobalVariableListItem(String key, String name, String valueJson, String description, List<String> workflows,
		boolean secret, List<String> addresses, String owner, AccessLevel access) {

	GlobalVariableListItem {
		workflows = workflows == null ? null : List.copyOf(workflows);
		addresses = addresses == null ? null : List.copyOf(addresses);
		Objects.requireNonNull(access, "access");
	}

	/** Without a name or a value: a log line can show the text of a record. */
	@Override
	public String toString() {
		return "GlobalVariableListItem[key=" + key + ", access=" + access + "]";
	}

}
