package io.opencelium.core.trigger.schedule;

import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;

import io.opencelium.core.trigger.shared.BodyProblem;
import io.opencelium.core.trigger.shared.BodyReader;
import io.opencelium.core.trigger.shared.FieldError;

enum ScheduleError {

	BODY_TOO_LARGE(HttpStatus.CONTENT_TOO_LARGE, "body-too-large",
			"The body of a request to a schedule must have at most " + BodyReader.MAX_BYTES + " bytes."),

	UNSUPPORTED_MEDIA_TYPE(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "unsupported-media-type",
			"The body must be JSON with the media type application/json."),

	INVALID_BODY(HttpStatus.BAD_REQUEST, "invalid-schedule-body",
			"The body of a request to a schedule must be exactly 1 JSON object that core can read, and no object in it can"
					+ " have the same key 2 times."),

	INVALID_FIELDS(HttpStatus.BAD_REQUEST, "invalid-schedule",
			"A field of the schedule breaks a rule. The field errors lists each field that breaks one."),

	/// The same response for an unknown workflow key and for no access: it must not show that the workflow exists.
	WORKFLOW_NOT_FOUND(HttpStatus.NOT_FOUND, "workflow-not-found", "No workflow of the OpenCelium user has this key."),

	/// The same response for an unknown schedule key and for no access to the workflow.
	SCHEDULE_NOT_FOUND(HttpStatus.NOT_FOUND, "schedule-not-found", "No schedule of the OpenCelium user has this key.");

	private static final String CODE_FIELD = "code";

	private static final String ERRORS_FIELD = "errors";

	private static final String KEYS_FIELD = "keys";

	private final HttpStatus status;

	private final String code;

	private final String detail;

	ScheduleError(HttpStatus status, String code, String detail) {
		this.status = status;
		this.code = code;
		this.detail = detail;
	}

	static ScheduleError of(BodyProblem problem) {
		return switch (problem) {
			case TOO_LARGE -> BODY_TOO_LARGE;
			case UNSUPPORTED_MEDIA_TYPE -> UNSUPPORTED_MEDIA_TYPE;
			case NOT_1_JSON_OBJECT -> INVALID_BODY;
		};
	}

	ResponseEntity<ProblemDetail> response() {
		return ResponseEntity.status(status).body(problem());
	}

	ResponseEntity<ProblemDetail> responseWithErrors(List<FieldError> errors) {
		ProblemDetail problem = problem();
		problem.setProperty(ERRORS_FIELD, ScheduleErrors.of(errors).errors());
		return ResponseEntity.status(status).body(problem);
	}

	ResponseEntity<ProblemDetail> responseWithKeys(List<String> keys) {
		ProblemDetail problem = problem();
		problem.setProperty(KEYS_FIELD, keys);
		return ResponseEntity.status(status).body(problem);
	}

	/// A problem detail is mutable, so each response gets its own.
	private ProblemDetail problem() {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
		problem.setProperty(CODE_FIELD, code);
		return problem;
	}

}
