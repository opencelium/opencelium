package io.opencelium.core.variables.shared;

import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;

/** The texts are fixed: a response must not repeat a value of the body, which can be a secret. */
public enum GlobalVariableError {

	BODY_TOO_LARGE(HttpStatus.CONTENT_TOO_LARGE, "body-too-large",
			"The body of a request to a global variable must have at most " + BodyReader.MAX_BYTES + " bytes."),

	UNSUPPORTED_MEDIA_TYPE(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "unsupported-media-type",
			"The body must be JSON with the media type application/json."),

	INVALID_BODY(HttpStatus.BAD_REQUEST, "invalid-global-variable-body",
			"The body of a request to a global variable must be exactly 1 JSON object that core can read, and no object"
					+ " in it can have the same key 2 times. The body of a change has 1 field or more."),

	INVALID_FIELDS(HttpStatus.BAD_REQUEST, "invalid-global-variable",
			"The global variable breaks a rule. The field errors lists each field that breaks one."),

	/** The same response for an unknown key and for no access: it must not show that the global variable exists. */
	NOT_FOUND(HttpStatus.NOT_FOUND, "global-variable-not-found",
			"No global variable of the OpenCelium user has this key."),

	/**
	 * Also for a global variable without access for the OpenCelium user: a name is unique in the tenant. The text must
	 * not name the owner or the key.
	 */
	NAME_IN_USE(HttpStatus.CONFLICT, "global-variable-name-in-use",
			"A global variable with this name exists. The comparison is not case-sensitive."),

	TOO_MANY(HttpStatus.CONFLICT, "too-many-global-variables",
			"The OpenCelium user owns the largest permitted number of global variables, or more. Delete global variables"
					+ " until the number is lower, then make a new one."),

	/** The same response for an unknown workflow key and for no access: it must not show that the workflow exists. */
	WORKFLOW_NOT_FOUND(HttpStatus.NOT_FOUND, "workflow-not-found",
			"The field workflows has a new workflow key that is not the key of a workflow of the OpenCelium user."),

	IN_USE(HttpStatus.CONFLICT, "global-variable-in-use",
			"A workflow or a connector uses the global variable, so core did not delete or change it. The fields"
					+ " workflows and connectors name each one that stops the request and that the OpenCelium user can"
					+ " read, and the field hidden counts the others."),

	LIST_BUSY(HttpStatus.SERVICE_UNAVAILABLE, "list-busy",
			"Core still sends another list of the global variables to the OpenCelium user. Try again later."),

	REVISION_REQUIRED(HttpStatus.PRECONDITION_REQUIRED, "revision-required",
			"A change needs the header If-Match with the revision number that the HTTP client read, for example \"3\"."
					+ " The value * is not permitted. Read the global variable to get its revision number."),

	REVISION_MISMATCH(HttpStatus.PRECONDITION_FAILED, "revision-mismatch",
			"The header If-Match is not the revision number of the global variable. Read the global variable again."),

	CHANGE_FAILED(HttpStatus.INTERNAL_SERVER_ERROR, "change-failed",
			"The change of the global variable failed. Read the global variable again to see whether core kept the"
					+ " change."),

	MAKE_FAILED(HttpStatus.INTERNAL_SERVER_ERROR, "make-failed", "The make of the global variable failed.");

	static final String CODE_FIELD = "code";

	static final String ERRORS_FIELD = "errors";

	static final String WORKFLOWS_FIELD = "workflows";

	static final String CONNECTORS_FIELD = "connectors";

	static final String HIDDEN_FIELD = "hidden";

	private final HttpStatus status;

	private final String code;

	private final String detail;

	GlobalVariableError(HttpStatus status, String code, String detail) {
		this.status = status;
		this.code = code;
		this.detail = detail;
	}

	public ResponseEntity<ProblemDetail> response() {
		return ResponseEntity.status(status).body(problem());
	}

	public ResponseEntity<ProblemDetail> responseWithErrors(List<FieldError> errors) {
		ProblemDetail problem = problem();
		problem.setProperty(ERRORS_FIELD, GlobalVariableErrors.of(errors).errors());
		return ResponseEntity.status(status).body(problem);
	}

	public ResponseEntity<ProblemDetail> responseWithUses(GlobalVariableInUse inUse) {
		ProblemDetail problem = problem();
		problem.setProperty(WORKFLOWS_FIELD, inUse.workflows());
		problem.setProperty(CONNECTORS_FIELD, inUse.connectors());
		problem.setProperty(HIDDEN_FIELD, inUse.hidden());
		return ResponseEntity.status(status).body(problem);
	}

	/** A problem detail is mutable, so each response gets its own. */
	private ProblemDetail problem() {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
		problem.setProperty(CODE_FIELD, code);
		return problem;
	}

}
