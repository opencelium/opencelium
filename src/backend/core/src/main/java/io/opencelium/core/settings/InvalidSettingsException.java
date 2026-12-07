package io.opencelium.core.settings;

import java.util.List;
import java.util.stream.Collectors;

/**
 * A change of the settings with an unknown setting group or setting key, a setting group that is not a JSON object, or
 * a value that is not valid. It names each such group or key and its problem, and never a value: a value can be a
 * credential.
 */
final class InvalidSettingsException extends RuntimeException {

	private final List<SettingError> errors;

	InvalidSettingsException(List<SettingError> errors) {
		super("The change of the settings has incorrect setting groups or keys: "
				+ errors.stream().map(SettingError::key).collect(Collectors.joining(", ")) + ".");
		this.errors = List.copyOf(errors);
	}

	/** Each incorrect setting group or setting key with its problem, in the order of the names. */
	List<SettingError> errors() {
		return errors;
	}

	/** The problem of 1 setting group or setting key of a change. */
	enum Problem {

		/** No feature declares the setting key, or no setting key has the setting group. */
		UNKNOWN_KEY("unknown-key"),

		/** The value has not the JSON form of the type of the setting, or it is outside the bounds, or a setting group is
		 * not a JSON object. */
		INVALID_VALUE("invalid-value");

		private final String code;

		Problem(String code) {
			this.code = code;
		}

		/** The text of the problem in an error response. */
		String code() {
			return code;
		}

	}

	/**
	 * @param key  the setting group or the setting key of the change
	 * @param code the problem of the group or the key in the error response: the code of a {@link Problem}, or the problem
	 *             code that the rule of a feature gave
	 */
	record SettingError(String key, String code) {

		SettingError(String key, Problem problem) {
			this(key, problem.code());
		}

	}

}
