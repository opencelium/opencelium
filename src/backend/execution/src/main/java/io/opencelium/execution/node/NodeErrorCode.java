package io.opencelium.execution.node;

/** The code of an error of a node. An error has the code in lower case with hyphens, for example {@code status-code}. */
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

	/** The field does not accept the JSON type of its value. */
	WRONG_TYPE,

	/** The field accepts the JSON type, but not the value. */
	INCORRECT_VALUE,

	/** The engine cannot write the format of the body. */
	UNKNOWN_FORMAT,

	/** The URL has no address. */
	NO_ADDRESS

}
