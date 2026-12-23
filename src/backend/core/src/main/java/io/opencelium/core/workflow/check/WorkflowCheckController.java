package io.opencelium.core.workflow.check;

import java.io.IOException;
import java.io.InputStream;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.config.ApiPath;
import io.opencelium.core.workflow.rules.WorkflowRules;
import io.opencelium.core.workflow.shared.BodyReader;
import io.opencelium.core.workflow.shared.BodyResult;
import io.opencelium.core.workflow.shared.CheckResponse;
import io.opencelium.core.workflow.shared.WorkflowBody;
import io.opencelium.core.workflow.shared.WorkflowError;
import io.opencelium.core.workflow.shared.WorkflowForm;
import io.opencelium.core.workflow.store.WorkflowService;

/**
 * The check endpoint of a workflow. The body of the request is the workflow, and the response has the status code 200
 * and each error and each warning of the workflow, also for a workflow with errors. Core keeps nothing. A session JWT
 * is sufficient.
 * <p>
 * {@link BodyReader} reads the body. A body larger than its limit gets the status code 413, and a media type other than
 * {@code application/json} gets 415.
 * <p>
 * The method takes only the 2 headers that it uses, and not all headers of the request: Spring writes each argument to
 * the log at the level TRACE, and the header {@code Authorization} holds the session JWT.
 */
@RestController
@Tag(name = "Workflow check", description = "The check of a workflow without a save.")
class WorkflowCheckController {

	private static final String PATH = ApiPath.PREFIX + "/workflows/check";

	private static final Log log = LogFactory.getLog(WorkflowCheckController.class);

	private final WorkflowService workflows;

	WorkflowCheckController(WorkflowService workflows) {
		this.workflows = workflows;
	}

	/**
	 * @param contentType   the media type of the body; {@code null} for a request without it
	 * @param contentLength the length of the body in bytes; {@code null} for a body in chunks
	 * @param body          the body of the request, the workflow
	 */
	@PostMapping(PATH)
	@Operation(summary = "Check a workflow",
			description = "The body is a workflow, as an HTTP client sends it for a make. The response names each error"
					+ " of its fields, of the fields of its nodes, of the order of its nodes, of the references of its"
					+ " nodes and of the limits of its draft. It also gives a warning for each if, each loop and each"
					+ " branch of a parallel without a node. A workflow with errors also gets the status code 200. Core"
					+ " saves nothing.",
			requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
					description = "The workflow, at most " + WorkflowBody.MAX_BYTES + " bytes.",
					content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
							schema = @Schema(implementation = WorkflowForm.class))))
	@ApiResponse(responseCode = "200", description = "The errors and the warnings of the workflow. A workflow without"
			+ " an error has an empty list of errors.",
			content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
					schema = @Schema(implementation = CheckResponse.class)))
	@ApiResponse(responseCode = "400", description = "invalid-workflow-body: the body is not exactly 1 JSON object, or"
			+ " an object in it has the same key 2 times, or it is above a limit of the JSON reader: 500 levels, a key of"
			+ " 50,000 characters, a number of 1,000 characters.")
	@ApiResponse(responseCode = "413", description = "body-too-large: the body is larger than " + WorkflowBody.MAX_BYTES
			+ " bytes.")
	@ApiResponse(responseCode = "415", description = "unsupported-media-type: the media type is not"
			+ " application/json.")
	@ApiResponse(responseCode = "500", description = "check-failed: the check ended with an unexpected error.")
	ResponseEntity<?> check(
			@Parameter(hidden = true) @RequestHeader(name = HttpHeaders.CONTENT_TYPE, required = false) String contentType,
			@Parameter(hidden = true) @RequestHeader(name = HttpHeaders.CONTENT_LENGTH, required = false) Long contentLength,
			@Parameter(hidden = true) InputStream body) throws IOException {
		return switch (BodyReader.readRequest(contentType, contentLength, body)) {
			case BodyResult.Refused refused -> refused.error().response();
			case BodyResult.Read read -> ResponseEntity.ok(WorkflowRules.examine(read.body()).toResponse());
		};
	}

	/**
	 * The check for the sender of the request, whose access level on the connector of each node counts.
	 *
	 * @param principal     the sender of the request
	 * @param contentType   the media type of the body; {@code null} for a request without it
	 * @param contentLength the length of the body in bytes; {@code null} for a body in chunks
	 * @param body          the body of the request, the workflow
	 */
	ResponseEntity<?> check(UserPrincipal principal, String contentType, Long contentLength, InputStream body)
			throws IOException {
		throw new UnsupportedOperationException();
	}

	/**
	 * An unexpected error of the check. The log line and the response name no value of the workflow, because the text
	 * of an exception can hold one: the log line holds only the class of the exception.
	 */
	@ExceptionHandler({ RuntimeException.class, IOException.class })
	ResponseEntity<ProblemDetail> checkFailed(Exception failure) {
		log.error("The check of a workflow failed with an exception of the class " + failure.getClass().getName()
				+ ".");
		return WorkflowError.CHECK_FAILED.response();
	}

}
