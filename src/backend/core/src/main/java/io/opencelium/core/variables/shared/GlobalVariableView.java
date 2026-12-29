package io.opencelium.core.variables.shared;

import java.util.List;
import java.util.Objects;

import io.opencelium.common.acl.AccessLevel;

public record GlobalVariableView(String key, String name, Object value, String description, List<String> workflows,
		boolean secret, List<String> addresses, String owner, AccessLevel access, long revision) {

	public GlobalVariableView {
		workflows = workflows == null ? null : List.copyOf(workflows);
		addresses = addresses == null ? null : List.copyOf(addresses);
		Objects.requireNonNull(access, "access");
	}

	/** Without a name or a value: a log line can show the text of a record. */
	@Override
	public String toString() {
		return "GlobalVariableView[key=" + key + ", access=" + access + ", revision=" + revision + "]";
	}

}
