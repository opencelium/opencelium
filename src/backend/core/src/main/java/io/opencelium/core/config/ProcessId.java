package io.opencelium.core.config;

public record ProcessId(String value) {

	public static ProcessId keptIn(DataDirectory dataDirectory) {
		throw new UnsupportedOperationException();
	}

}
