package io.opencelium.core.connector.store;

import java.time.Instant;

/**
 * A value that a test got from an authentication step and that the connector session keeps until the end of its
 * lifetime.
 *
 * @param value the value, for example a token; the connector keeps it only in the secret storage
 * @param end   the end of its lifetime
 */
public record KeptValue(String value, Instant end) {

	/** Only the end: a log line can show the text of a record, and the value can be a credential. */
	@Override
	public String toString() {
		return "KeptValue[end=" + end + "]";
	}

}
