package io.opencelium.core.connector.store;

import java.time.Instant;

public record KeptValue(String value, Instant end) {

	/** Without the value: a log line can show this text, and the value can be a credential. */
	@Override
	public String toString() {
		return "KeptValue[end=" + end + "]";
	}

}
