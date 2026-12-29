package io.opencelium.execution.node;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Later nodes can read it. So a placeholder outside an expression is still its text, because the value of the item can
 * be a credential.
 */
public record FilledRequest(Map<String, ?> parts) {

	public FilledRequest {
		// Not Map.copyOf: the body can be the JSON value null.
		parts = Collections.unmodifiableMap(new LinkedHashMap<>(parts));
	}

	/**
	 * Only the names of the parts: a value of the run can be a credential, and a log line can show the text of a
	 * record.
	 */
	@Override
	public String toString() {
		return "FilledRequest[parts=" + parts.keySet() + "]";
	}

	/** Without any content of the part, so that no later node can read the secret. */
	public record SecretPart() {

	}

}
