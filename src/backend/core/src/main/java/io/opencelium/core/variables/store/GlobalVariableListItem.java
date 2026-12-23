package io.opencelium.core.variables.store;

import java.util.List;
import java.util.Objects;

import io.opencelium.common.acl.AccessLevel;

/**
 * A global variable of the list for the OpenCelium user who lists.
 *
 * @param key         the global variable key
 * @param name        the name
 * @param valueJson   the JSON text of the value, which is the text {@code null} for a JSON {@code null}; {@code null}
 *                    when the value is too large for a list. The JSON text of the mask for a secret global variable
 * @param description the description, or {@code null}
 * @param workflows   the workflow keys of the workflow limit; {@code null} when each workflow can use the global variable
 * @param secret      {@code true} for a secret global variable
 * @param addresses   the addresses of the secret; {@code null} for a global variable that is not secret
 * @param owner       the username of the owner, or {@code null} when the owner does not exist any more
 * @param access      the access level of the OpenCelium user who lists
 */
record GlobalVariableListItem(String key, String name, String valueJson, String description, List<String> workflows,
		boolean secret, List<String> addresses, String owner, AccessLevel access) {

	GlobalVariableListItem {
		workflows = workflows == null ? null : List.copyOf(workflows);
		addresses = addresses == null ? null : List.copyOf(addresses);
		Objects.requireNonNull(access, "access");
	}

	/**
	 * Without the name, the value, the description, the workflow limit, the addresses and the owner: a log line can show
	 * the text of a record.
	 */
	@Override
	public String toString() {
		return "GlobalVariableListItem[key=" + key + ", access=" + access + "]";
	}

}
