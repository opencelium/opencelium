package io.opencelium.execution.node;

import java.util.Locale;

import io.opencelium.execution.ocel.CalculationError;
import io.opencelium.execution.request.RequestOutcome;

/**
 * The code of an error of a node. An error has the code in lower case with hyphens, for example {@code status-code}. An
 * HTTP client compares this text, so a constant keeps its name.
 */
public enum NodeErrorCode {

	/** The engine cannot connect to the proxy, or the proxy refuses the request. */
	PROXY,

	/** The engine cannot connect to the host. */
	NO_CONNECTION,

	/** The TLS connection fails, for example because the trust store refuses the TLS certificate. */
	TLS,

	/** The status code of the response is outside {@code 2XX}, also a redirect. */
	STATUS_CODE,

	/** The full response does not come in the time limit. */
	TIMEOUT,

	/** The response body is larger than the size limit of the run. */
	TOO_LARGE,

	/** The list has more pages than the limit of the run. */
	TOO_MANY_PAGES,

	/** The list gives a next cursor or a next URL that a request of the list already used. */
	REPEATED_PAGE,

	/**
	 * The next URL of the list has another address than the first request, no address, or a username or a password, or
	 * it is no text.
	 */
	NEXT_ADDRESS,

	/** An error condition of the operation of the invoker applies to a {@code 2XX} response. */
	ERROR_CONDITION,

	/** The response to an authentication step has no value for a step item. */
	NO_VALUE,

	/**
	 * A value is above a limit of the run: the response that the error conditions or the pagination read, the value of a
	 * reference, the calculation of an expression, or the text of a value in a text with other characters. Also: a script
	 * needs more time or more memory than a limit permits, or its result is too large for a field.
	 */
	ABOVE_LIMIT,

	/** The run has no value for a reference of the field, or for a part of its expression. */
	MISSING_VALUE,

	/** A reference of the field reads a part of a request that got the value of a secret global variable. */
	SECRET_IN_REQUEST,

	/** An expression of a header uses the value of a secret global variable at a place that does not copy it. */
	SECRET_NOT_PERMITTED,

	/** The field does not accept the JSON type of its value. */
	WRONG_TYPE,

	/**
	 * The field accepts the JSON type, but not the value. Also: the engine cannot make an authentication step, or the next
	 * cursor or the next URL of a list is too long.
	 */
	INCORRECT_VALUE,

	/**
	 * The condition of an IF gives another value than {@code true} or {@code false}. Also: a script gives no value, or a value
	 * without a JSON form.
	 */
	WRONG_RESULT,

	/** The engine cannot write the format of the body. Also: a page of a list is no JSON. */
	UNKNOWN_FORMAT,

	/** The URL has no address, or a value of the send moves its address. */
	NO_ADDRESS,

	/**
	 * The URL of an {@code operation} node, or an authentication step that the node needs, has an address that the
	 * connector does not accept. Also: the URL of a {@code request} node has an address that a secret global variable in a
	 * header does not accept.
	 */
	NEW_ADDRESS,

	/** A reference to a secret global variable is at another place than a header of a {@code request} node. */
	SECRET_PLACE,

	/** The code of a script stops with an error. */
	SCRIPT_FAILED;

	/** @return the code as the errors of a run have it, for example {@code status-code} */
	public String text() {
		return name().toLowerCase(Locale.ROOT).replace('_', '-');
	}

	/** @return the code of an expression whose calculation gave this error */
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

	/** @return the code of a failed request with this reason */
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
