package io.opencelium.core.settings;

import java.util.List;
import java.util.stream.Collectors;

/** Names the keys only: a value can be a credential. */
final class InvalidSettingsException extends RuntimeException {

	private final List<SettingError> errors;

	InvalidSettingsException(List<SettingError> errors) {
		super("The change of the settings has incorrect setting groups or keys: "
				+ errors.stream().map(SettingError::key).collect(Collectors.joining(", ")) + ".");
		this.errors = List.copyOf(errors);
	}

	List<SettingError> errors() {
		return errors;
	}

	enum Problem {

		UNKNOWN_KEY("unknown-key"),

		INVALID_VALUE("invalid-value");

		private final String code;

		Problem(String code) {
			this.code = code;
		}

		String code() {
			return code;
		}

	}

	record SettingError(String key, String code) {

		SettingError(String key, Problem problem) {
			this(key, problem.code());
		}

	}

}
