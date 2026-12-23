package io.opencelium.core.workflow.edit;

import java.io.IOException;
import java.io.InputStream;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.config.ApiDocs;
import io.opencelium.core.config.ApiPath;
import io.opencelium.core.config.ApiProblem;
import io.opencelium.core.config.IfMatch;
import io.opencelium.core.workflow.shared.CheckResponse;
import io.opencelium.core.workflow.shared.WorkflowBody;
import io.opencelium.core.workflow.shared.WorkflowError;
import io.opencelium.core.workflow.shared.WorkflowForm;
import io.opencelium.core.workflow.shared.WorkflowResponse;

/**
 * The endpoint of the change of a workflow. It makes 1 call of {@link WorkflowChangeService}, which holds the order of
 * the checks, and changes the result into a response. A session JWT is sufficient. The request has the header
 * {@code If-Match} with the revision number that the HTTP client read.
 * <p>
 * An OpenCelium user without access to the workflow gets the same response as for a key that no workflow has. The
 * security filter chain answers a sender that was deleted after its login and an access level that is too low.
 * <p>
 * An unexpected error of the change gets the error {@code change-failed}. The log line and the response name no value of
 * the workflow, because the text of an exception can hold one: the log line holds only the class of the exception. A
 * connection that fails during the read of the body is no error of the change, so the servlet container handles it.
 */
@RestController
@Tag(name = "Workflow changes", description = "The change of a workflow by its owner or by the tenant admin, with the"
		+ " revision number that the HTTP client read.")
class WorkflowEditController {

	private static final String KEY_PATH = ApiPath.PREFIX + "/workflows/{key}";

	private static final Log log = LogFactory.getLog(WorkflowEditController.class);

	private final WorkflowChangeService changes;

	WorkflowEditController(WorkflowChangeService changes) {
		this.changes = changes;
	}

	/**
	 * The status codes come in this order: 404 of the access, 428 and 412 of the revision number, 415, 413 and 400 of the
	 * body, and then 409 of the name.
	 *
	 * @param ifMatch       the header {@code If-Match}; {@code null} for a request without it
	 * @param contentType   the media type of the body; {@code null} for a request without it
	 * @param contentLength the length of the body in bytes; {@code null} for a body in chunks
	 * @param body          the body of the request, which the service reads only after the access and the revision number
	 * @throws IOException when the connection to the HTTP client fails during the read of the body
	 */
	@PutMapping(KEY_PATH)
	@Operation(summary = "Change a workflow",
			description = "Replaces the name, the description and the draft of a workflow with those of the body, which has"
					+ " the form of a make. A description or a layout that the body does not have is removed. The workflow"
					+ " keeps its key and its owner. Only the owner and the tenant admin have access. Core compares each"
					+ " node with the stored node of its alias. A node has a change when a field other than its name"
					+ " differs. The OpenCelium user needs the access level execute on the connector and on the global"
					+ " variables of each new node and of each changed node. For a node without a change, a missing access"
					+ " level gives only a warning. The response is the read form of the changed workflow, with the next"
					+ " revision number in the header ETag. Core keeps the full change or nothing. A tenant admin that was"
					+ " deleted after its login gets the answer to a request without a valid token.",
			requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
					description = "The full workflow after the change, at most " + WorkflowBody.MAX_BYTES + " bytes.",
					content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
							schema = @Schema(implementation = WorkflowForm.class))))
	@Parameter(name = HttpHeaders.IF_MATCH, in = ParameterIn.HEADER, required = true,
			schema = @Schema(type = "string"), description = "The revision number that the HTTP client read, as the"
					+ " strong entity tag of the header ETag of the read, for example \"3\". The value * is not"
					+ " permitted.")
	@ApiResponse(responseCode = "200", description = "Core keeps the change: the read form of the changed workflow. The"
			+ " header ETag is the next revision number.",
			content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
					schema = @Schema(implementation = WorkflowResponse.class)))
	@ApiResponse(responseCode = "400", description = "invalid-workflow: the workflow has an error. The fields errors and"
			+ " warnings name each error and each warning, the same as the check of the workflow with its key."
			+ " invalid-workflow-body: the body is not exactly 1 JSON object, or an object in it has the same key 2 times,"
			+ " or it is above a limit of the JSON reader: 500 levels, a key of 50,000 characters, a number of 1,000"
			+ " characters.",
			content = @Content(mediaType = ApiDocs.PROBLEM_JSON,
					schema = @Schema(allOf = { ApiProblem.class, CheckResponse.class })))
	@ApiResponse(responseCode = "404", description = "workflow-not-found: no workflow has the key, or the OpenCelium user"
			+ " has no access to it.")
	@ApiResponse(responseCode = "409", description = "workflow-name-in-use: the owner of the workflow has another"
			+ " workflow with the workflow name. The comparison is not case-sensitive. A change of only the case of the"
			+ " own name is permitted.")
	@ApiResponse(responseCode = "412", description = "revision-mismatch: the header If-Match is not the revision number"
			+ " of the workflow. Another write changed the workflow, or the header is wrong. Read the workflow again.")
	@ApiResponse(responseCode = "413", description = "body-too-large: the body is larger than " + WorkflowBody.MAX_BYTES
			+ " bytes, or the workflow is too large for the database. The database needs more bytes than the JSON text for"
			+ " some values, for example for a long list of small numbers.")
	@ApiResponse(responseCode = "415", description = "unsupported-media-type: the media type is not"
			+ " application/json.")
	@ApiResponse(responseCode = "428", description = "revision-required: the request has no header If-Match, or the"
			+ " header is *.")
	@ApiResponse(responseCode = "500", description = "change-failed: the change ended with an unexpected error. Read the"
			+ " workflow again to see whether core kept the change.")
	ResponseEntity<?> change(@AuthenticationPrincipal UserPrincipal principal,
			@Parameter(description = "The workflow key.") @PathVariable String key,
			@Parameter(hidden = true) @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) String ifMatch,
			@Parameter(hidden = true) @RequestHeader(name = HttpHeaders.CONTENT_TYPE, required = false) String contentType,
			@Parameter(hidden = true) @RequestHeader(name = HttpHeaders.CONTENT_LENGTH, required = false) Long contentLength,
			@Parameter(hidden = true) InputStream body) throws IOException {
		try {
			return responseOf(changes.change(principal, key, IfMatch.of(ifMatch), contentType, contentLength, body));
		}
		catch (AuthenticationException | AccessDeniedException refused) {
			throw refused;
		}
		catch (RuntimeException failure) {
			log.error("The change of a workflow failed with an exception of the class " + failure.getClass().getName()
					+ ".");
			return WorkflowError.CHANGE_FAILED.response();
		}
	}

	private static ResponseEntity<?> responseOf(ChangeResult result) {
		return switch (result) {
			case ChangeResult.Changed changed -> WorkflowResponse.of(HttpStatus.OK, changed.workflow());
			case ChangeResult.Invalid invalid -> WorkflowError.INVALID_WORKFLOW.responseWith(invalid.check());
			case ChangeResult.Refused refused -> refused.error().response();
		};
	}

}
