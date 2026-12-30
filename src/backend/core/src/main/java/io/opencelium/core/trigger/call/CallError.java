package io.opencelium.core.trigger.call;

import java.util.List;

import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

import io.opencelium.core.trigger.shared.FieldError;
import io.opencelium.core.trigger.shared.FieldErrorEntry;

/// The texts are fixed: a response must not repeat a value of the request or of a stored document. Only the names in
/// `errors` come from the stored webhook.
enum CallError {

	/// The same response for each reason: it must not show that the webhook exists.
	WEBHOOK_NOT_FOUND(HttpStatus.NOT_FOUND, "webhook-not-found", "No webhook accepts this call."),

	METHOD_NOT_ALLOWED(HttpStatus.METHOD_NOT_ALLOWED, "method-not-allowed",
			"A call of a webhook cannot have this method. The header Allow names the permitted methods."),

	BODY_TOO_LARGE(HttpStatus.CONTENT_TOO_LARGE, "body-too-large", "The body of the call is larger than the installation"
			+ " permits."),

	PARAMETERS_INCORRECT(HttpStatus.BAD_REQUEST, "parameters-incorrect", "A value that the webhook expects is missing or"
			+ " incorrect. The field errors names each such value."),

	RUN_SKIPPED(HttpStatus.CONFLICT, "run-skipped", "Another run of the workflow waits or is open, and the workflow has the"
			+ " choice skip for its second start."),

	TOO_MANY_WAITING(HttpStatus.TOO_MANY_REQUESTS, "too-many-waiting", "The run queue is full."),

	START_FAILED(HttpStatus.INTERNAL_SERVER_ERROR, "start-failed", "The start of the workflow failed.");

	private final HttpStatus status;

	private final String code;

	private final String detail;

	CallError(HttpStatus status, String code, String detail) {
		this.status = status;
		this.code = code;
		this.detail = detail;
	}

	HttpStatus status() {
		return status;
	}

	CallProblem problem() {
		return problemWith(null);
	}

	ResponseEntity<CallProblem> response() {
		return responseWith(problem());
	}

	ResponseEntity<CallProblem> responseWithErrors(List<FieldError> errors) {
		return responseWith(problemWith(CallErrors.of(errors).errors()));
	}

	private CallProblem problemWith(@Nullable List<FieldErrorEntry> errors) {
		return new CallProblem(status.getReasonPhrase(), status.value(), detail, code, errors);
	}

	private ResponseEntity<CallProblem> responseWith(CallProblem problem) {
		return ResponseEntity.status(status).contentType(MediaType.APPLICATION_PROBLEM_JSON).body(problem);
	}

}
