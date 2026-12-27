package io.opencelium.execution.node;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The field {@code request} of a node in 1 execution, which later nodes can read. Each reference and each expression in it
 * has its value, and each script its result. A placeholder outside an expression is still its text, for example
 * <code>{token}</code>, because its value can be a credential. An escaped placeholder has no backslash, as in the request.
 *
 * @param parts each part that the node has, by its name in the node: {@code path}, {@code query}, {@code header} and
 *              {@code body}. The path and the query are objects with 1 JSON value for each name. The header part is an
 *              object with each header of the node that the request sends, and each value in it is a text. When a header
 *              names a secret global variable, the full header part is a {@link SecretPart}. The body is a JSON value,
 *              which can be {@code null}.
 */
public record FilledRequest(Map<String, ?> parts) {

	/** Copies the names of the parts, so that the object does not change after its constructor. */
	public FilledRequest {
		parts = Collections.unmodifiableMap(new LinkedHashMap<>(parts));
	}

	/** Only the names of the parts: a value of the run can be a credential, and a log line shows a record. */
	@Override
	public String toString() {
		return "FilledRequest[parts=" + parts.keySet() + "]";
	}

	/**
	 * The mark in place of a part that got the value of a secret global variable. It has no content of the part, so no
	 * later node can read the secret or another value of this part.
	 */
	public record SecretPart() {

	}

}
