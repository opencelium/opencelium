package io.opencelium.core.variables.shared;

import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;

/**
 * The error responses of the endpoints of the global variables. Each has the problem-details form of RFC 9457 with the
 * extra field {@value #CODE_FIELD}: the HTTP client reads the code, not the text. The text of an error is fixed, so a
 * response never repeats a value of the body. The error {@code invalid-global-variable} has the more field
 * {@value #ERRORS_FIELD}, with 1 entry for each field that breaks a rule. The error {@code global-variable-in-use} has
 * the 2 more fields {@value #WORKFLOWS_FIELD} and {@value #HIDDEN_FIELD}.
 */
public enum GlobalVariableError {

	/** The body is larger than {@value BodyReader#MAX_BYTES} bytes. */
	BODY_TOO_LARGE(HttpStatus.CONTENT_TOO_LARGE, "body-too-large",
			"The body of a request to a global variable must have at most " + BodyReader.MAX_BYTES + " bytes."),

	/** The media type of the body is not {@code application/json}. */
	UNSUPPORTED_MEDIA_TYPE(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "unsupported-media-type",
			"The body must be JSON with the media type application/json."),

	/**
	 * The strict reader refuses the body: it is not JSON, it is another JSON value than 1 object, it is empty, it has
	 * text after the object, an object in it repeats a key, or it has too many levels for the JSON parser. Also the body
	 * of a change without a field.
	 */
	INVALID_BODY(HttpStatus.BAD_REQUEST, "invalid-global-variable-body",
			"The body of a request to a global variable must be exactly 1 JSON object that core can read, and no object"
					+ " in it can have the same key 2 times. The body of a change has 1 field or more."),

	/** A field of the body breaks a rule. The field {@value #ERRORS_FIELD} lists each such field. */
	INVALID_FIELDS(HttpStatus.BAD_REQUEST, "invalid-global-variable",
			"The global variable breaks a rule. The field errors lists each field that breaks one."),

	/**
	 * No global variable of the current tenant has the key, or the OpenCelium user has no access level on the global
	 * variable. The 2 cases give this same response, so that it does not show that the global variable exists.
	 */
	NOT_FOUND(HttpStatus.NOT_FOUND, "global-variable-not-found",
			"No global variable of the OpenCelium user has this key."),

	/**
	 * A global variable of the current tenant has the name, also one without an access level for the OpenCelium user:
	 * a workflow names a global variable only by its name. The response names no owner and no key.
	 */
	NAME_IN_USE(HttpStatus.CONFLICT, "global-variable-name-in-use",
			"A global variable with this name exists. The comparison is not case-sensitive."),

	/**
	 * The OpenCelium user owns the largest number of global variables that a make permits, or more. The global variables
	 * of other owners do not count, so the response shows nothing about them.
	 */
	TOO_MANY(HttpStatus.CONFLICT, "too-many-global-variables",
			"The OpenCelium user owns the largest permitted number of global variables, or more. Delete global variables"
					+ " until the number is lower, then make a new one."),

	/**
	 * The request adds a workflow key to the workflow limit, and no workflow of the current tenant has the key, or the
	 * OpenCelium user has no access to the workflow. The 2 cases give this same response, so that it does not show that
	 * the workflow exists. The text does not name the key. The code is the one of the workflow endpoints.
	 */
	WORKFLOW_NOT_FOUND(HttpStatus.NOT_FOUND, "workflow-not-found",
			"The field workflows has a new workflow key that is not the key of a workflow of the OpenCelium user."),

	/**
	 * A workflow has a reference to the global variable, and the delete or the change makes the reference incorrect. The
	 * field {@value #WORKFLOWS_FIELD} names each such workflow that the OpenCelium user can read, and
	 * {@value #HIDDEN_FIELD} counts the others. The global variable is not changed.
	 */
	IN_USE(HttpStatus.CONFLICT, "global-variable-in-use",
			"A workflow uses the global variable, so core did not delete or change it. The field workflows names each such"
					+ " workflow that the OpenCelium user can read, and the field hidden counts the others."),

	/**
	 * Core sends only 1 list at a time to each OpenCelium user, and this list waited for the end of another one longer than
	 * the limit, or too many lists of the user wait already. The same request can succeed later.
	 */
	LIST_BUSY(HttpStatus.SERVICE_UNAVAILABLE, "list-busy",
			"Core still sends another list of the global variables to the OpenCelium user. Try again later."),

	/** A change has no header {@code If-Match}, or the header is {@code *}. */
	REVISION_REQUIRED(HttpStatus.PRECONDITION_REQUIRED, "revision-required",
			"A change needs the header If-Match with the revision number that the HTTP client read, for example \"3\"."
					+ " The value * is not permitted. Read the global variable to get its revision number."),

	/**
	 * The header {@code If-Match} of a change is not the revision number of the global variable: another revision
	 * number, a weak entity tag, or an entity tag that is no revision number. Another write changed the global variable,
	 * or the header is wrong. The global variable is not changed.
	 */
	REVISION_MISMATCH(HttpStatus.PRECONDITION_FAILED, "revision-mismatch",
			"The header If-Match is not the revision number of the global variable. Read the global variable again."),

	/**
	 * A change ended with an unexpected error. The text says nothing of the cause, because the text of an exception can
	 * hold a value of the body. The change can be kept or not, so the HTTP client reads the global variable again.
	 */
	CHANGE_FAILED(HttpStatus.INTERNAL_SERVER_ERROR, "change-failed",
			"The change of the global variable failed. Read the global variable again to see whether core kept the"
					+ " change."),

	/**
	 * A make ended with an unexpected error. The text says nothing of the cause, because the text of an exception can
	 * hold a value of the body.
	 */
	MAKE_FAILED(HttpStatus.INTERNAL_SERVER_ERROR, "make-failed", "The make of the global variable failed.");

	static final String CODE_FIELD = "code";

	static final String ERRORS_FIELD = "errors";

	static final String WORKFLOWS_FIELD = "workflows";

	static final String HIDDEN_FIELD = "hidden";

	private final HttpStatus status;

	private final String code;

	private final String detail;

	GlobalVariableError(HttpStatus status, String code, String detail) {
		this.status = status;
		this.code = code;
		this.detail = detail;
	}

	/** The response with a new problem detail: a problem detail is mutable, so no response shares one. */
	public ResponseEntity<ProblemDetail> response() {
		return ResponseEntity.status(status).body(problem());
	}

	/**
	 * The response as {@link #response()} gives it, with the more field {@value #ERRORS_FIELD}.
	 *
	 * @param errors the fields that break a rule
	 */
	public ResponseEntity<ProblemDetail> responseWithErrors(List<FieldError> errors) {
		ProblemDetail problem = problem();
		problem.setProperty(ERRORS_FIELD, GlobalVariableErrors.of(errors).errors());
		return ResponseEntity.status(status).body(problem);
	}

	/**
	 * The response as {@link #response()} gives it, with the more fields {@value #WORKFLOWS_FIELD} and
	 * {@value #HIDDEN_FIELD}.
	 *
	 * @param inUse the workflows that stop the request
	 */
	public ResponseEntity<ProblemDetail> responseWithWorkflows(GlobalVariableInUse inUse) {
		ProblemDetail problem = problem();
		problem.setProperty(WORKFLOWS_FIELD, inUse.workflows());
		problem.setProperty(HIDDEN_FIELD, inUse.hidden());
		return ResponseEntity.status(status).body(problem);
	}

	private ProblemDetail problem() {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
		problem.setProperty(CODE_FIELD, code);
		return problem;
	}

}
