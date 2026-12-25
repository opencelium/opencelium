package io.opencelium.common.transport;

import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

/**
 * The data of 1 global variable for a run, as the tenant has it at the start. A secret global variable has its value only
 * as a ciphertext with the key of the run, together with the addresses that a request can send the secret to. The text of
 * the record shows no value and no ciphertext.
 *
 * @param value     the value of a global variable that is not secret, a JSON value: a {@link java.util.Map}, a
 *                  {@link java.util.List}, a {@link String}, a {@link Number}, a {@link Boolean} or {@code null};
 *                  {@code null} also for a secret global variable
 * @param secret    the ciphertext of the value of a secret global variable, for the place
 *                  {@link CiphertextPlace#ofGlobalVariable}; {@code null} for a global variable that is not secret
 * @param addresses the addresses of the secret, each as {@code scheme://host:port}; empty for a global variable that is
 *                  not secret
 */
public record GlobalVariableData(Object value, String secret, Set<String> addresses) {

	/** Copies the addresses. The copy stays fast when many addresses have 1 hash code. */
	public GlobalVariableData {
		addresses = Collections.unmodifiableSet(new HashSet<>(addresses));
	}

	/** Without the value and the ciphertext: a log line can show the text of a record. */
	@Override
	public String toString() {
		return "GlobalVariableData[secret=" + (secret != null) + ", addresses=" + addresses.size() + "]";
	}

}
