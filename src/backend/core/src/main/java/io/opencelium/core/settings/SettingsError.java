package io.opencelium.core.settings;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;

/** The texts are fixed: an error response must not repeat a value of the request, which can be a credential. */
enum SettingsError {

	INVALID_SETTINGS(HttpStatus.BAD_REQUEST, "invalid-settings",
			"The change has an unknown setting group or setting key, or a value that is not valid. The field errors "
					+ "names each one."),

	BAD_REQUEST(HttpStatus.BAD_REQUEST, "bad-request",
			"The body must be 1 JSON object of setting groups, each with the names and values of its settings."),

	MIXED_OWNERS(HttpStatus.BAD_REQUEST, "mixed-owners",
			"The change has installation settings and tenant settings. Send the settings of 1 owner in each change."),

	SETTINGS_CHANGED(HttpStatus.CONFLICT, "settings-changed",
			"Another change of the same list setting, or of a secret or its address, was saved during this change, so "
					+ "nothing changed. Read the settings again and send the change again.");

	static final String CODE_FIELD = "code";

	static final String ERRORS_FIELD = "errors";

	private final HttpStatus status;

	private final String code;

	private final String detail;

	SettingsError(HttpStatus status, String code, String detail) {
		this.status = status;
		this.code = code;
		this.detail = detail;
	}

	ProblemDetail problem() {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
		problem.setProperty(CODE_FIELD, code);
		return problem;
	}

}
