package io.opencelium.core.proxy;

import java.util.Arrays;
import java.util.Optional;

/**
 * The mode of the proxy of a connector: the global proxy of the tenant, the own proxy of the connector, or no proxy.
 * Each mode has its text in the API and in the stored connector.
 */
public enum ProxyMode {

	/** The requests of the connector go through the global proxy of the tenant, when the tenant has one. */
	INHERIT("inherit"),

	/** The requests of the connector go through the own proxy of the connector. */
	OWN("own"),

	/** The requests of the connector go without a proxy. */
	NONE("none");

	private final String text;

	ProxyMode(String text) {
		this.text = text;
	}

	/** @return the text of the mode in the API and in the stored connector, for example {@code inherit} */
	public String text() {
		return text;
	}

	/**
	 * @param text the text of a mode, as a body or a stored connector gives it; the comparison is exact
	 * @return the mode with the text; empty when no mode has it
	 */
	public static Optional<ProxyMode> of(String text) {
		return Arrays.stream(values()).filter(mode -> mode.text.equals(text)).findFirst();
	}

}
