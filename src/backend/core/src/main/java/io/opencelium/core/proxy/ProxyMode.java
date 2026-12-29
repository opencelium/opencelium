package io.opencelium.core.proxy;

import java.util.Arrays;
import java.util.Optional;

/** The API and the stored connectors hold these texts. */
public enum ProxyMode {

	INHERIT("inherit"),

	OWN("own"),

	NONE("none");

	private final String text;

	ProxyMode(String text) {
		this.text = text;
	}

	public String text() {
		return text;
	}

	public static Optional<ProxyMode> of(String text) {
		return Arrays.stream(values()).filter(mode -> mode.text.equals(text)).findFirst();
	}

}
