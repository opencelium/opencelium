package io.opencelium.common.transport;

import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

/**
 * {@code secret} is a ciphertext, and a request may send its plaintext only to an address of {@code addresses}. Only
 * {@code secret} shows a secret global variable: {@code value} is {@code null} also for the JSON value {@code null}.
 */
public record GlobalVariableData(Object value, String secret, Set<String> addresses) {

	public GlobalVariableData {
		addresses = Collections.unmodifiableSet(new HashSet<>(addresses));
	}

	/** Without the value and the ciphertext: a log line can show the text of a record. */
	@Override
	public String toString() {
		return "GlobalVariableData[secret=" + (secret != null) + ", addresses=" + addresses.size() + "]";
	}

}
