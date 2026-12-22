package io.opencelium.core.workflow.check;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Optional;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.InvalidMediaTypeException;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import io.opencelium.core.config.ApiPath;
import io.opencelium.core.workflow.rules.CheckResult;
import io.opencelium.core.workflow.rules.Finding;
import io.opencelium.core.workflow.rules.WorkflowRules;
import io.opencelium.core.workflow.shared.WorkflowBody;
import io.opencelium.core.workflow.shared.WorkflowError;

/**
 * The check endpoint of a workflow. The body of the request is the workflow, and the response has the status code 200
 * and each error and each warning of the workflow, also for a workflow with errors. Core keeps nothing. A session JWT
 * is sufficient.
 * <p>
 * The method reads the body itself, and not as a request body of Spring MVC, because the limit of a request body of
 * Spring MVC is smaller than a workflow. A body larger than the limit gets the status code 413: at once when the header
 * {@code Content-Length} gives a size above the limit, and else after a read of at most 1 byte more than the limit, so
 * a large body never fills the memory. A media type other than {@code application/json} gets 415.
 * <p>
 * The method takes only the 2 headers that it uses, and not all headers of the request: Spring writes each argument to
 * the log at the level TRACE, and the header {@code Authorization} holds the session JWT.
 */
@RestController
@Tag(name = "Workflow check", description = "The check of a workflow without a save.")
class WorkflowCheckController {

	private static final String PATH = ApiPath.PREFIX + "/workflows/check";

	private static final Log log = LogFactory.getLog(WorkflowCheckController.class);

	/**
	 * @param contentType   the media type of the body; {@code null} for a request without it
	 * @param contentLength the length of the body in bytes; {@code null} for a body in chunks
	 * @param body          the body of the request, the workflow
	 */
	@PostMapping(PATH)
	@Operation(summary = "Check a workflow",
			description = "The body is a workflow, as an HTTP client sends it for a make. The response names each error"
					+ " of its fields, of the fields of its nodes, of the order of its nodes and of the limits of its"
					+ " draft. It also gives a warning for each if, each loop and each branch of a parallel without a"
					+ " node. A workflow with errors also gets the status code 200. Core saves nothing.",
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
		if (!isJson(contentType)) {
			return WorkflowError.UNSUPPORTED_MEDIA_TYPE.response();
		}
		if (contentLength != null && contentLength > WorkflowBody.MAX_BYTES) {
			return WorkflowError.BODY_TOO_LARGE.response();
		}
		byte[] json = body.readNBytes(WorkflowBody.MAX_BYTES + 1);
		if (json.length > WorkflowBody.MAX_BYTES) {
			return WorkflowError.BODY_TOO_LARGE.response();
		}
		Optional<WorkflowBody> workflow = WorkflowBody.parse(json);
		if (workflow.isEmpty()) {
			return WorkflowError.INVALID_WORKFLOW_BODY.response();
		}
		return ResponseEntity.ok(CheckResponse.of(WorkflowRules.examine(workflow.get())));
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

	/** A media type with a parameter, for example a character set, is also JSON. A media type that is not valid is not. */
	private static boolean isJson(String contentType) {
		try {
			return contentType != null
					&& MediaType.APPLICATION_JSON.equalsTypeAndSubtype(MediaType.parseMediaType(contentType));
		}
		catch (InvalidMediaTypeException notAMediaType) {
			return false;
		}
	}

	/**
	 * The JSON form of a check result.
	 *
	 * @param errors   the errors of the workflow
	 * @param warnings the warnings of the workflow
	 */
	@Schema(name = "WorkflowCheckResult", description = "The result of the check of a workflow.")
	record CheckResponse(
			@Schema(description = "The errors of the workflow, 100 or less. Core refuses a save of a workflow with an"
					+ " error.") List<Entry> errors,
			@Schema(description = "The warnings of the workflow, 100 or less. A warning does not refuse a save.")
			List<Entry> warnings) {

		static CheckResponse of(CheckResult result) {
			return new CheckResponse(result.errors().stream().map(Entry::of).toList(),
					result.warnings().stream().map(Entry::of).toList());
		}

		/** Only the number of entries: Spring writes the body of a response to the log at the level DEBUG. */
		@Override
		public String toString() {
			return "CheckResponse[errors=" + errors.size() + ", warnings=" + warnings.size() + "]";
		}

	}

	/**
	 * The JSON form of 1 error or 1 warning. It never holds a value of the workflow.
	 *
	 * @param alias   the alias of the node with the part, or of the node that the entry with the part names; not in the
	 *                JSON form for each other part
	 * @param path    the JSON Pointer of the incorrect part
	 * @param code    the code
	 * @param message the fixed message of the code
	 */
	@Schema(name = "WorkflowFinding", description = "1 error or 1 warning of a workflow. It never holds a value of the"
			+ " workflow.")
	record Entry(
			@Schema(description = "Only for a part of a node, and for an entry of the order that names a node of the"
					+ " workflow: the alias of the node.")
			@JsonInclude(JsonInclude.Include.NON_NULL) String alias,
			@Schema(description = "The JSON Pointer (RFC 6901) of the incorrect part in the body, for example"
					+ " /draft/nodes/createCI_1/connector. For a missing field, the JSON Pointer that the field would"
					+ " have.") String path,
			@Schema(description = "The code: unknown-field, missing-field, wrong-type, outside-limits,"
					+ " control-character, invalid-value, invalid-alias, unknown-marker, node-not-in-order,"
					+ " alias-repeated, alias-unknown, order-too-deep or block-empty. The code block-empty is a"
					+ " warning, and each other code is an error.") String code,
			@Schema(description = "The fixed message of the code.") String message) {

		static Entry of(Finding finding) {
			return new Entry(finding.alias(), finding.path(), finding.code().code(), finding.code().message());
		}

	}

}
