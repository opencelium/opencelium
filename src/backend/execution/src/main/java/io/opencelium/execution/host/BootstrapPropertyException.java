package io.opencelium.execution.host;

import java.util.Optional;

public final class BootstrapPropertyException extends RuntimeException {

	private final String propertyName;

	private final String action;

	public BootstrapPropertyException(String propertyName, String message) {
		this(propertyName, message, null, null);
	}

	public BootstrapPropertyException(String propertyName, String message, Throwable cause) {
		this(propertyName, message, null, cause);
	}

	/**
	 * Leave the {@code cause} out when its text can quote a secret: the log shows it at {@code DEBUG}. Without an
	 * {@code action}, the start error advises to set the property.
	 */
	public BootstrapPropertyException(String propertyName, String message, String action, Throwable cause) {
		super(message, cause);
		this.propertyName = propertyName;
		this.action = action;
	}

	public String propertyName() {
		return propertyName;
	}

	public Optional<String> action() {
		return Optional.ofNullable(action);
	}

}
