package io.opencelium.core.trigger.webhook;

import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;

import io.opencelium.core.trigger.shared.BodyProblem;
import io.opencelium.core.trigger.shared.BodyReader;
import io.opencelium.core.trigger.shared.FieldError;

enum WebhookError {

	BODY_TOO_LARGE(HttpStatus.CONTENT_TOO_LARGE, "body-too-large",
			"The body of a request to a webhook must have at most " + BodyReader.MAX_BYTES + " bytes."),

	UNSUPPORTED_MEDIA_TYPE(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "unsupported-media-type",
			"The body must be JSON with the media type application/json."),

	INVALID_BODY(HttpStatus.BAD_REQUEST, "invalid-webhook-body",
			"The body of a request to a webhook must be exactly 1 JSON object that core can read, and no object in it can"
					+ " have the same key 2 times."),

	INVALID_FIELDS(HttpStatus.BAD_REQUEST, "invalid-webhook",
			"A field of the webhook breaks a rule. The field errors lists each field that breaks one."),

	/// The same response for an unknown workflow key and for no access: it must not show that the workflow exists.
	WORKFLOW_NOT_FOUND(HttpStatus.NOT_FOUND, "workflow-not-found", "No workflow of the OpenCelium user has this key."),

	/// The same response for an unknown webhook key and for no access to the workflow.
	WEBHOOK_NOT_FOUND(HttpStatus.NOT_FOUND, "webhook-not-found", "No webhook of the OpenCelium user has this key.");

	private static final String CODE_FIELD = "code";

	private static final String ERRORS_FIELD = "errors";

	private final HttpStatus status;

	private final String code;

	private final String detail;

	WebhookError(HttpStatus status, String code, String detail) {
		this.status = status;
		this.code = code;
		this.detail = detail;
	}

	static WebhookError of(BodyProblem problem) {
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
		problem.setProperty(ERRORS_FIELD, WebhookErrors.of(errors).errors());
		return ResponseEntity.status(status).body(problem);
	}

	/// A problem detail is mutable, so each response gets its own.
	private ProblemDetail problem() {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
		problem.setProperty(CODE_FIELD, code);
		return problem;
	}

}
