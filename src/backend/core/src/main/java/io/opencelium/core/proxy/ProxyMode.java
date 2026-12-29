package io.opencelium.core.proxy;

import java.util.Arrays;
import java.util.Optional;

/** The text of a mode is in the API and in the stored connectors, so a change of a text breaks both. */
public enum ProxyMode {

	/** The global proxy of the tenant, when the tenant has one. */
	INHERIT("inherit"),

	/** The own proxy of the connector. */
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
