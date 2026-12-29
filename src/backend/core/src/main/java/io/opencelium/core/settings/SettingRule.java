package io.opencelium.core.settings;

import java.util.Optional;

@FunctionalInterface
public interface SettingRule {

	boolean validate(Object value);

	/**
	 * The settings service calls only this method, so an override must also apply {@link #validate}. The code must be a
	 * fixed text and no part of {@code value}, which can hold a new secret as plaintext. {@code stored} is {@code null}
	 * without a database value.
	 */
	default Optional<String> problemOf(Object value, Object stored) {
		return validate(value) ? Optional.empty() : Optional.of(InvalidSettingsException.Problem.INVALID_VALUE.code());
	}

}
