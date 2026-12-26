package io.opencelium.core.connector.shared;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;

import io.opencelium.core.connector.values.ValueError;

/**
 * The error responses of the connector endpoints. Each has the problem-details form of RFC 9457 with the extra field
 * {@value #CODE_FIELD}: the HTTP client reads the code, not the text. The text of an error is fixed, so a response never
 * repeats a value of the body: a value can be a credential. The error {@code invalid-connector} has the more field
 * {@value #ERRORS_FIELD}, with 1 entry for each field or item that breaks a rule, and never a value of the body. The
 * error {@code invoker-not-found} has the more field {@value #KEYS_FIELD} with the invoker key of the body, which the
 * HTTP client sent. The error {@code connector-not-found} of 1 connector has no more field, so that it is the same for a
 * connector key that no connector has and for a connector without an access level for the OpenCelium user. For a
 * delete of a list it has the more field {@value #KEYS_FIELD} with each connector key of the body that no connector
 * has for the OpenCelium user, which the HTTP client sent. The error {@code values-missing} of a connector test has
 * the more field {@value #MISSING_FIELD} with the name of each required item without a value, and the error
 * {@code new-address} has the more field {@value #ADDRESS_FIELD} with the address of the request of the test as
 * {@code scheme://host:port}. Both come from the items of the invoker and from the URL of its test operation, and an
 * address holds no secret.
 */
public enum ConnectorError {

	/** The body is larger than {@value ConnectorBodyLimitAdvice#MAX_BODY_BYTES} bytes. */
	BODY_TOO_LARGE(HttpStatus.CONTENT_TOO_LARGE, "body-too-large",
			"The body of a request to a connector endpoint must have at most " + ConnectorBodyLimitAdvice.MAX_BODY_BYTES
					+ " bytes."),

	/**
	 * The JSON parser refuses the body: it is not JSON, it is another JSON value than 1 object, or it is empty. The
	 * text of the parser can quote a value of the body, so the response has this text only.
	 */
	INVALID_CONNECTOR_BODY(HttpStatus.BAD_REQUEST, "invalid-connector-body",
			"The body of a request to a connector endpoint must be 1 JSON object."),

	/**
	 * The media type of the body is not one that the endpoint reads: {@code application/json}, and for a change also
	 * {@code application/merge-patch+json}.
	 */
	UNSUPPORTED_MEDIA_TYPE(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "unsupported-media-type",
			"The body must be JSON with the media type application/json. A change of a connector also accepts the"
					+ " media type application/merge-patch+json."),

	/**
	 * A field of the body breaks a rule of the body table, or an item breaks a value rule. The field
	 * {@value #ERRORS_FIELD} lists each field and each item.
	 */
	INVALID_CONNECTOR(HttpStatus.BAD_REQUEST, "invalid-connector",
			"The connector breaks a rule of the body table or a value rule. The field errors lists each field and each"
					+ " item."),

	/**
	 * No invoker of the OpenCelium user has the invoker key. An invoker key that no invoker has and the key of an
	 * invoker without an access level for the OpenCelium user give this same response, so that the response does not
	 * show that the invoker exists.
	 */
	INVOKER_NOT_FOUND(HttpStatus.NOT_FOUND, "invoker-not-found", "No invoker of the OpenCelium user has this key."),

	/**
	 * No connector of the current tenant has the connector key, or the OpenCelium user has no access level on the
	 * connector. The 2 cases give this same response, so that it does not show that the connector exists. It has no
	 * more field, except for a delete of a list, where the field {@value #KEYS_FIELD} names each such key of the body.
	 */
	CONNECTOR_NOT_FOUND(HttpStatus.NOT_FOUND, "connector-not-found",
			"No connector of the OpenCelium user has this key."),

	/**
	 * The body of a delete of a list is not {@code {"keys": ["<connector key>", ...]}} with 1 to
	 * {@value ConnectorBodyLimitAdvice#MAX_DELETE_KEYS} connector keys, for example because it is not JSON, it has
	 * another field, or it has no connector key or more than {@value ConnectorBodyLimitAdvice#MAX_DELETE_KEYS}.
	 */
	INVALID_DELETE_REQUEST(HttpStatus.BAD_REQUEST, "invalid-delete-request",
			"The body of a delete of a list must be {\"keys\": [\"<connector key>\", ...]} with 1 to "
					+ ConnectorBodyLimitAdvice.MAX_DELETE_KEYS + " connector keys."),

	/** The owner has a connector with the connector name. The comparison is not case-sensitive. */
	CONNECTOR_NAME_IN_USE(HttpStatus.CONFLICT, "connector-name-in-use",
			"The OpenCelium user has a connector with this connector name. The comparison is not case-sensitive."),

	/** The invoker of the connector has no test operation, so a test has no request to send. */
	NO_TEST_OPERATION(HttpStatus.CONFLICT, "no-test-operation",
			"The invoker of the connector has no test operation, so core sends no request."),

	/**
	 * A required item of the invoker has no value, so a test has no value for its placeholders. The field
	 * {@value #MISSING_FIELD} names each such item.
	 */
	VALUES_MISSING(HttpStatus.CONFLICT, "values-missing",
			"A required item of the invoker has no value, so core sends no request. The field missing names each such"
					+ " item."),

	/** The URL of the request of the test has no address, so core sends no request. */
	NO_ADDRESS(HttpStatus.CONFLICT, "no-address",
			"The URL of the request of the test has no address, so core sends no request."),

	/**
	 * The address of the request of the test is not an accepted address of the connector, so core sends no request.
	 * The field {@value #ADDRESS_FIELD} gives the address.
	 */
	NEW_ADDRESS(HttpStatus.CONFLICT, "new-address",
			"The address of the request of the test is not an accepted address of the connector, so core sends no"
					+ " request. The field address gives it."),

	/**
	 * Core still does other connector tests: of the OpenCelium user, and none of them ended in time, or of all users
	 * together. Core sent no request and kept the stored result, and the same test can succeed later.
	 */
	TESTS_BUSY(HttpStatus.SERVICE_UNAVAILABLE, "tests-busy",
			"Core still does other connector tests. Core sent no request for this test. Try again later."),

	/** A change has no header {@code If-Match}, or the header is {@code *}. */
	REVISION_REQUIRED(HttpStatus.PRECONDITION_REQUIRED, "revision-required",
			"A change needs the header If-Match with the revision number that the HTTP client read, for example \"3\"."
					+ " The value * is not permitted. Read the connector to get its revision number."),

	/**
	 * The header {@code If-Match} of a change is not the revision number of the connector: another revision number, a
	 * weak entity tag, or an entity tag that is no revision number. Another write changed the connector, or the header
	 * is wrong. The connector is not changed.
	 */
	REVISION_MISMATCH(HttpStatus.PRECONDITION_FAILED, "revision-mismatch",
			"The header If-Match is not the revision number of the connector. Read the connector again."),

	/**
	 * A make ended with an unexpected error. The text says nothing of the cause, because the text of an exception can
	 * hold a value of the body.
	 */
	MAKE_FAILED(HttpStatus.INTERNAL_SERVER_ERROR, "make-failed", "The make of the connector failed.");

	static final String CODE_FIELD = "code";

	static final String KEYS_FIELD = "keys";

	static final String ERRORS_FIELD = "errors";

	static final String MISSING_FIELD = "missing";

	static final String ADDRESS_FIELD = "address";

	private final HttpStatus status;

	private final String code;

	private final String detail;

	ConnectorError(HttpStatus status, String code, String detail) {
		this.status = status;
		this.code = code;
		this.detail = detail;
	}

	/** @return the error code of the response, for a log line */
	String code() {
		return code;
	}

	/** The response with a new problem detail: a problem detail is mutable, so no response shares one. */
	public ResponseEntity<ProblemDetail> response() {
		return ResponseEntity.status(status).body(problem());
	}

	/**
	 * The response as {@link #response()} gives it, with the more field {@value #KEYS_FIELD}.
	 *
	 * @param keys the keys of the request that the error names: the invoker key, or each unknown connector key
	 */
	public ResponseEntity<ProblemDetail> response(List<String> keys) {
		ProblemDetail problem = problem();
		problem.setProperty(KEYS_FIELD, keys);
		return ResponseEntity.status(status).body(problem);
	}

	/**
	 * The response as {@link #response()} gives it, with the more field {@value #ERRORS_FIELD}.
	 *
	 * @param errors the fields and the items that break a rule: first the fields, then the items
	 */
	public ResponseEntity<ProblemDetail> responseWithErrors(List<Entry> errors) {
		ProblemDetail problem = problem();
		problem.setProperty(ERRORS_FIELD, errors);
		return ResponseEntity.status(status).body(problem);
	}

	/**
	 * The response as {@link #response()} gives it, with the more field {@value #MISSING_FIELD}.
	 *
	 * @param items the name of each required item of the invoker without a value
	 */
	public ResponseEntity<ProblemDetail> responseWithMissing(List<String> items) {
		ProblemDetail problem = problem();
		problem.setProperty(MISSING_FIELD, items);
		return ResponseEntity.status(status).body(problem);
	}

	/**
	 * The response as {@link #response()} gives it, with the more field {@value #ADDRESS_FIELD}.
	 *
	 * @param address the address of the request of the test as {@code scheme://host:port}; it holds no secret
	 */
	public ResponseEntity<ProblemDetail> responseWithAddress(String address) {
		ProblemDetail problem = problem();
		problem.setProperty(ADDRESS_FIELD, address);
		return ResponseEntity.status(status).body(problem);
	}

	private ProblemDetail problem() {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
		problem.setProperty(CODE_FIELD, code);
		return problem;
	}

	/**
	 * 1 field or 1 item that breaks a rule, as the field {@value #ERRORS_FIELD} gives it. An entry has the name of the
	 * field or the name of the item and a fixed problem code, never a value of the body.
	 *
	 * @param field   the name of the field of the body that breaks a rule of the body table; {@code null} for an item
	 * @param item    the name of the item that breaks a value rule; {@code null} for a field
	 * @param problem the problem code
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	@Schema(name = "ConnectorErrorEntry", description = "1 field of the body or 1 item of the values that breaks a"
			+ " rule. An entry has the name of the field or the name of the item, and never a value of the body.")
	public record Entry(@Schema(description = "Only for a field: the name of the field of the body that breaks a rule"
			+ " of the body table.") String field,
			@Schema(description = "Only for an item: the name of the item in the field values that breaks a value"
					+ " rule.") String item,
			@Schema(description = "The problem code, for example wrong-type, outside-limits or missing-value. The"
					+ " description of the status code 400 names each code.") String problem) {

		public static Entry of(FieldError error) {
			return new Entry(error.field(), null, error.problem().code());
		}

		public static Entry of(ValueError error) {
			return new Entry(null, error.item(), error.problem().code());
		}

	}

}
