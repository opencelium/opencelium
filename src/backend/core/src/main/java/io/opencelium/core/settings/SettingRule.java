package io.opencelium.core.settings;

import java.util.Optional;

@FunctionalInterface
public interface SettingRule {

	/**
	 * A reset with {@code null} does not call the rule. A list item without its secret field keeps the stored secret or
	 * has none.
	 */
	boolean validate(Object value);

	/**
	 * The settings service calls only this method, so an override must also apply {@link #validate}. The code must be
	 * fixed, because {@code value} can hold a new secret, and have only a to z and hyphens, else the response has
	 * {@code invalid-value}. {@code stored} is {@code null} without a database value.
	 */
	default Optional<String> problemOf(Object value, Object stored) {
		return validate(value) ? Optional.empty() : Optional.of(InvalidSettingsException.Problem.INVALID_VALUE.code());
	}

}
