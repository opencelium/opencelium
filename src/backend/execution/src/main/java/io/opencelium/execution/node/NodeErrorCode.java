package io.opencelium.execution.node;

import java.util.Locale;

import io.opencelium.execution.ocel.CalculationError;
import io.opencelium.execution.request.RequestOutcome;

/**
 * The name gives the code in the errors of a run. Core stores this text and HTTP clients compare it, so a constant must
 * keep its name.
 */
public enum NodeErrorCode {

	PROXY,

	NO_CONNECTION,

	TLS,

	STATUS_CODE,

	TIMEOUT,

	TOO_LARGE,

	TOO_MANY_PAGES,

	REPEATED_PAGE,

	NEXT_ADDRESS,

	ERROR_CONDITION,

	NO_VALUE,

	ABOVE_LIMIT,

	MISSING_VALUE,

	SECRET_IN_REQUEST,

	SECRET_NOT_PERMITTED,

	WRONG_TYPE,

	INCORRECT_VALUE,

	WRONG_RESULT,

	UNKNOWN_FORMAT,

	NO_ADDRESS,

	NEW_ADDRESS,

	SECRET_PLACE,

	SCRIPT_FAILED,

	SPLIT_WITH_PAGING,

	SPLIT_BODY_FORMAT,

	ELEMENT_TOO_LARGE,

	REQUEST_LOST;

	public String text() {
		return name().toLowerCase(Locale.ROOT).replace('_', '-');
	}

	static NodeErrorCode of(CalculationError error) {
		return switch (error) {
			case MISSING_VALUE -> MISSING_VALUE;
			case WRONG_TYPE -> WRONG_TYPE;
			case INCORRECT_VALUE -> INCORRECT_VALUE;
			case WRONG_RESULT -> WRONG_RESULT;
			case SECRET_NOT_PERMITTED -> SECRET_NOT_PERMITTED;
			case SECRET_IN_REQUEST -> SECRET_IN_REQUEST;
			case ABOVE_LIMIT -> ABOVE_LIMIT;
		};
	}

	static NodeErrorCode of(RequestOutcome.Reason reason) {
		return switch (reason) {
			case INCORRECT_VALUE -> INCORRECT_VALUE;
			case PROXY -> PROXY;
			case NO_CONNECTION -> NO_CONNECTION;
			case TLS -> TLS;
			case STATUS_CODE -> STATUS_CODE;
			case TIMEOUT -> TIMEOUT;
			case TOO_LARGE -> TOO_LARGE;
			case ERROR_CONDITION -> ERROR_CONDITION;
			case NO_VALUE -> NO_VALUE;
		};
	}

}
