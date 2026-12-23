package io.opencelium.core.variables.shared;

import java.util.List;
import java.util.Objects;

import io.opencelium.common.acl.AccessLevel;

/**
 * The read form of 1 global variable for 1 OpenCelium user.
 *
 * @param key         the global variable key
 * @param name        the name
 * @param value       the value, a JSON value; {@code null} for a JSON {@code null}, and always
 *                    {@value FieldRules#SECRET_MASK} for a secret global variable
 * @param description the description, or {@code null}
 * @param workflows   the workflow limit: the keys of the only workflows that can use the global variable; {@code null}
 *                    when each workflow can use it
 * @param secret      {@code true} for a secret global variable
 * @param addresses   the addresses that a request can send the secret to, each as {@code scheme://host:port};
 *                    {@code null} for a global variable that is not secret
 * @param owner       the username of the owner, or {@code null} when the owner does not exist any more
 * @param access      the access level of the OpenCelium user who reads
 * @param revision    the revision number
 */
public record GlobalVariableView(String key, String name, Object value, String description, List<String> workflows,
		boolean secret, List<String> addresses, String owner, AccessLevel access, long revision) {

	public GlobalVariableView {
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
		return "GlobalVariableView[key=" + key + ", access=" + access + ", revision=" + revision + "]";
	}

}
