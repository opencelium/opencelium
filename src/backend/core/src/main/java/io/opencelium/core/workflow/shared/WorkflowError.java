package io.opencelium.core.workflow.shared;

import java.util.List;
import java.util.Optional;

import com.fasterxml.jackson.annotation.JsonValue;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;

import io.opencelium.core.config.IfMatch;

/**
 * An HTTP client compares the code, so a code must not change. The texts are fixed and hold no value of the body, which
 * can be a credential. Only the fields {@code index} and {@code step} of an error repeat texts of the body.
 */
public enum WorkflowError {

	BODY_TOO_LARGE(HttpStatus.CONTENT_TOO_LARGE, "body-too-large",
			"The body and the JSON text of the workflow must each have at most " + WorkflowBody.MAX_BYTES + " bytes. A"
					+ " template file, also as the body of its upload, and the body of a delete of workflow templates have"
					+ " their own limits. A workflow and a workflow template must not be too large for the database."),

	INVALID_WORKFLOW_BODY(HttpStatus.BAD_REQUEST, "invalid-workflow-body",
			"The body for a workflow or a workflow template must be exactly 1 JSON object that core can read, and no"
					+ " object in it can have the same key 2 times."),

	INVALID_WORKFLOW(HttpStatus.BAD_REQUEST, "invalid-workflow",
			"The workflow has an error. The field errors names each error, and the field warnings each warning."),

	INVALID_PATCH_BODY(HttpStatus.BAD_REQUEST, "invalid-patch-body",
			"The body of a JSON Patch must be exactly 1 JSON array that core can read, and no object in it can have the"
					+ " same key 2 times."),

	INVALID_PATCH(HttpStatus.BAD_REQUEST, "invalid-patch",
			"The JSON Patch has an incorrect operation, or it has too many operations. The field operation is the index of"
					+ " the operation, from 0."),

	PATCH_FAILED(HttpStatus.CONFLICT, "patch-failed",
			"An operation of the JSON Patch does not agree with the workflow, so core kept no change. The field operation"
					+ " is the index of the operation, from 0."),

	INVALID_WORKFLOW_TEMPLATE(HttpStatus.BAD_REQUEST, "invalid-workflow-template",
			"The workflow template has an error. The field errors names each error, and the field warnings each warning."),

	UNKNOWN_TEMPLATE_FORMAT(HttpStatus.BAD_REQUEST, "unknown-template-format",
			"The template file has no field format, or core does not know its value. Or the old template file has no"
					+ " version 4.4 or later."),

	INVALID_OLD_TEMPLATE(HttpStatus.BAD_REQUEST, "invalid-old-template",
			"The steps of the old template file give no order, or a field binding names no method or no field. The field"
					+ " index has the index of the step, or null without one."),

	INCOMPLETE_OLD_TEMPLATE(HttpStatus.BAD_REQUEST, "incomplete-old-template",
			"This step has no body in the old template file, so the file is not complete. Make the template again in the"
					+ " earlier OpenCelium version, and upload the new file."),

	POSSIBLE_CREDENTIAL(HttpStatus.BAD_REQUEST, "possible-credential",
			"A value can be a typed credential, and a template file has no place for a warning. The field warnings names"
					+ " each one. With the field acceptWarnings true, core gives the template file."),

	UNSUPPORTED_MEDIA_TYPE(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "unsupported-media-type",
			"The body for a workflow or a workflow template must have the media type application/json, or for a PATCH"
					+ " request of a workflow a JSON Patch with the media type " + BodyReader.JSON_PATCH + "."),

	/** The same response for an unknown key and for no access: it must not show that the workflow exists. */
	NOT_FOUND(HttpStatus.NOT_FOUND, "workflow-not-found", "No workflow of the OpenCelium user has this key."),

	NAME_IN_USE(HttpStatus.CONFLICT, "workflow-name-in-use",
			"The owner has another workflow with this workflow name. The comparison is not case-sensitive."),

	/** The same response for an unknown key and for no access: it must not show that the workflow template exists. */
	TEMPLATE_NOT_FOUND(HttpStatus.NOT_FOUND, "workflow-template-not-found",
			"No workflow template of the OpenCelium user has this key."),

	TEMPLATE_NAME_IN_USE(HttpStatus.CONFLICT, "workflow-template-name-in-use",
			"The owner has another workflow template with this name. The comparison is not case-sensitive."),

	INVALID_DELETE_REQUEST(HttpStatus.BAD_REQUEST, "invalid-delete-request",
			"The body of a delete of more than 1 workflow template must be {\"keys\": [\"<template key>\", ...]} with 1"
					+ " to " + WorkflowBody.MAX_TEMPLATE_DELETE_KEYS + " template keys."),

	REVISION_REQUIRED(HttpStatus.PRECONDITION_REQUIRED, "revision-required",
			"A change needs the header If-Match with the revision number that the HTTP client read, for example \"3\"."
					+ " The value * is not permitted. Read the workflow or the workflow template to get its revision"
					+ " number."),

	REVISION_MISMATCH(HttpStatus.PRECONDITION_FAILED, "revision-mismatch",
			"The header If-Match is not the revision number of the workflow or of the workflow template. Read it again."),

	WORKFLOWS_BUSY(HttpStatus.SERVICE_UNAVAILABLE, "workflows-busy",
			"Core still works on another workflow request of this user. Core kept nothing. Try again later."),

	SCRIPTS_BUSY(HttpStatus.SERVICE_UNAVAILABLE, "scripts-busy",
			"Core is busy with the scripts of other requests and did not examine the scripts of this workflow in time. Core"
					+ " kept nothing. Try again later."),

	CHECK_FAILED(HttpStatus.INTERNAL_SERVER_ERROR, "check-failed", "The check of the workflow failed."),

	MAKE_FAILED(HttpStatus.INTERNAL_SERVER_ERROR, "make-failed",
			"The make of the workflow or of the workflow template failed."),

	CHANGE_FAILED(HttpStatus.INTERNAL_SERVER_ERROR, "change-failed",
			"The change of the workflow or of the workflow template failed. Read it again to see whether core kept the"
					+ " change."),

	READ_FAILED(HttpStatus.INTERNAL_SERVER_ERROR, "read-failed",
			"The read of the workflow or of the workflow template failed.");

	public static final String BUSY_TEXT = "workflows-busy: core handles only 1 workflow request at a time for each"
			+ " OpenCelium user: a list, a read, a check, a make, an upload, a change or a download, also for a workflow"
			+ " template. This request waited 5 seconds for the end of another one, or too many requests of the user wait"
			+ " already. Core keeps nothing. Try again later.";

	public static final String READER_REFUSAL_TEXT = "an object in it has the same key 2 times, or it is above a limit of"
			+ " the JSON reader: 500 levels, a key of " + WorkflowBody.MAX_KEY_BYTES + " bytes in UTF-8, a number of 1,000"
			+ " characters.";

	static final String CODE_FIELD = "code";

	static final String ERRORS_FIELD = "errors";

	static final String WARNINGS_FIELD = "warnings";

	static final String OPERATION_FIELD = "operation";

	static final String KEYS_FIELD = "keys";

	static final String INDEX_FIELD = "index";

	static final String STEP_FIELD = "step";

	private final HttpStatus status;

	private final String code;

	private final String detail;

	WorkflowError(HttpStatus status, String code, String detail) {
		this.status = status;
		this.code = code;
		this.detail = detail;
	}

	/** Empty when the header {@code If-Match} names the stored revision number. */
	public static Optional<WorkflowError> unmetRevision(IfMatch ifMatch, long stored) {
		return switch (ifMatch) {
			case IfMatch.Missing _ -> Optional.of(REVISION_REQUIRED);
			case IfMatch.NoRevision _ -> Optional.of(REVISION_MISMATCH);
			case IfMatch.Revision given -> given.number() == stored ? Optional.empty() : Optional.of(REVISION_MISMATCH);
		};
	}

	public String code() {
		return code;
	}

	public ResponseEntity<ProblemDetail> response() {
		return ResponseEntity.status(status).body(problem());
	}

	public ResponseEntity<ProblemDetail> responseWith(CheckResponse check) {
		ProblemDetail problem = problem();
		problem.setProperty(ERRORS_FIELD, check.errors());
		problem.setProperty(WARNINGS_FIELD, check.warnings());
		return ResponseEntity.status(status).body(problem);
	}

	public ResponseEntity<ProblemDetail> responseWithKeys(List<String> keys) {
		ProblemDetail problem = problem();
		problem.setProperty(KEYS_FIELD, keys);
		return ResponseEntity.status(status).body(problem);
	}

	public ResponseEntity<ProblemDetail> responseWithOperation(int operation) {
		ProblemDetail problem = problem();
		problem.setProperty(OPERATION_FIELD, operation);
		return ResponseEntity.status(status).body(problem);
	}

	/** The field is in the body also without an index. */
	public ResponseEntity<ProblemDetail> responseWithIndex(@Nullable String index) {
		ProblemDetail problem = problem();
		problem.setProperty(INDEX_FIELD, new TextOfTheFile(index));
		return ResponseEntity.status(status).body(problem);
	}

	public ResponseEntity<ProblemDetail> responseWithStep(String index, String step) {
		ProblemDetail problem = problem();
		problem.setProperty(INDEX_FIELD, new TextOfTheFile(index));
		problem.setProperty(STEP_FIELD, new TextOfTheFile(step));
		return ResponseEntity.status(status).body(problem);
	}

	/** A problem detail is mutable, so each response gets its own. */
	private ProblemDetail problem() {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
		problem.setProperty(CODE_FIELD, code);
		return problem;
	}

	/** Its text form is empty, because Spring writes a response to the log, and the text can be a credential. */
	private record TextOfTheFile(@JsonValue @Nullable String text) {

		@Override
		public String toString() {
			return "";
		}

	}

}
