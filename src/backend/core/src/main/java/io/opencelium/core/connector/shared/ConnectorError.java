package io.opencelium.core.connector.shared;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;

import io.opencelium.core.connector.values.ValueError;

/**
 * The texts are fixed. A response repeats only keys and names of the request, never a value, which can be a credential.
 */
public enum ConnectorError {

	BODY_TOO_LARGE(HttpStatus.CONTENT_TOO_LARGE, "body-too-large",
			"The body of a request to a connector endpoint must have at most " + ConnectorBodyLimitAdvice.MAX_BODY_BYTES
					+ " bytes."),

	INVALID_CONNECTOR_BODY(HttpStatus.BAD_REQUEST, "invalid-connector-body",
			"The body of a request to a connector endpoint must be 1 JSON object."),

	UNSUPPORTED_MEDIA_TYPE(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "unsupported-media-type",
			"The body must be JSON with the media type application/json. A change of a connector also accepts the"
					+ " media type application/merge-patch+json."),

	INVALID_CONNECTOR(HttpStatus.BAD_REQUEST, "invalid-connector",
			"The connector breaks a rule of the body table or a value rule. The field errors lists each field and each"
					+ " item."),

	/** The same answer for an unknown key and for no access: it must not show that the invoker exists. */
	INVOKER_NOT_FOUND(HttpStatus.NOT_FOUND, "invoker-not-found", "No invoker of the OpenCelium user has this key."),

	/** The same answer for an unknown key and for no access: it must not show that the connector exists. */
	CONNECTOR_NOT_FOUND(HttpStatus.NOT_FOUND, "connector-not-found",
			"No connector of the OpenCelium user has this key."),

	INVALID_DELETE_REQUEST(HttpStatus.BAD_REQUEST, "invalid-delete-request",
			"The body of a delete of a list must be {\"keys\": [\"<connector key>\", ...]} with 1 to "
					+ ConnectorBodyLimitAdvice.MAX_DELETE_KEYS + " connector keys."),

	CONNECTOR_NAME_IN_USE(HttpStatus.CONFLICT, "connector-name-in-use",
			"The OpenCelium user has a connector with this connector name. The comparison is not case-sensitive."),

	NO_TEST_OPERATION(HttpStatus.CONFLICT, "no-test-operation",
			"The invoker of the connector has no test operation, so core sends no request."),

	/** 1 text for all causes: it must not show to the sender that the global variable exists. */
	GLOBAL_VARIABLE_NOT_USABLE(HttpStatus.CONFLICT, "global-variable-not-usable",
			"The item %s of the connector cannot use %s, so core sends no request. The global variable is unknown, the"
					+ " owner of the connector does not have the access level execute on it, or the reference breaks"
					+ " another rule."),

	VALUES_MISSING(HttpStatus.CONFLICT, "values-missing",
			"A required item of the invoker has no value, so core sends no request. The field missing names each such"
					+ " item."),

	NO_ADDRESS(HttpStatus.CONFLICT, "no-address",
			"The URL of a request of the test has no address, so core does not send this request."),

	NEW_ADDRESS(HttpStatus.CONFLICT, "new-address",
			"Core does not send a request of the test, because its address is not permitted. The address must be an"
					+ " accepted address of the connector and an address of each secret global variable of the connector."
					+ " The field address gives the address."),

	TESTS_BUSY(HttpStatus.SERVICE_UNAVAILABLE, "tests-busy",
			"Core still does other connector tests. Core sent no request for this test. Try again later."),

	REVISION_REQUIRED(HttpStatus.PRECONDITION_REQUIRED, "revision-required",
			"A change needs the header If-Match with the revision number that the HTTP client read, for example \"3\"."
					+ " The value * is not permitted. Read the connector to get its revision number."),

	REVISION_MISMATCH(HttpStatus.PRECONDITION_FAILED, "revision-mismatch",
			"The header If-Match is not the revision number of the connector. Read the connector again."),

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

	String code() {
		return code;
	}

	public ResponseEntity<ProblemDetail> response() {
		return ResponseEntity.status(status).body(problem());
	}

	public ResponseEntity<ProblemDetail> response(List<String> keys) {
		ProblemDetail problem = problem();
		problem.setProperty(KEYS_FIELD, keys);
		return ResponseEntity.status(status).body(problem);
	}

	public ResponseEntity<ProblemDetail> responseWithErrors(List<Entry> errors) {
		ProblemDetail problem = problem();
		problem.setProperty(ERRORS_FIELD, errors);
		return ResponseEntity.status(status).body(problem);
	}

	public ResponseEntity<ProblemDetail> responseWithMissing(List<String> items) {
		ProblemDetail problem = problem();
		problem.setProperty(MISSING_FIELD, items);
		return ResponseEntity.status(status).body(problem);
	}

	/** {@code name} is {@code null} for an incorrect reference, which has no correct name. */
	public ResponseEntity<ProblemDetail> responseWithGlobalVariable(String item, @Nullable String name) {
		ProblemDetail problem = problem();
		problem.setDetail(
				detail.formatted(item, name == null ? "a global variable" : "the global variable " + name));
		return ResponseEntity.status(status).body(problem);
	}

	public ResponseEntity<ProblemDetail> responseWithAddress(String address) {
		ProblemDetail problem = problem();
		problem.setProperty(ADDRESS_FIELD, address);
		return ResponseEntity.status(status).body(problem);
	}

	/** A problem detail is mutable, so each response gets its own. */
	private ProblemDetail problem() {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
		problem.setProperty(CODE_FIELD, code);
		return problem;
	}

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
