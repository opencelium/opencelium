package io.opencelium.core.trigger.webhook;

public enum CallRefusal {

	WEBHOOK_OFF("webhook-off"),

	WRONG_CALL_FORM("wrong-call-form"),

	BODY_TOO_LARGE("body-too-large"),

	PARAMETERS_INCORRECT("parameters-incorrect"),

	RUN_SKIPPED("run-skipped"),

	TOO_MANY_WAITING("too-many-waiting");

	private final String code;

	CallRefusal(String code) {
		this.code = code;
	}

	/// The database and the REST API have this text.
	String code() {
		return code;
	}

}
