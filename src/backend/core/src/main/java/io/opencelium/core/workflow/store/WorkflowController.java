package io.opencelium.core.workflow.store;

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
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.authz.MemberOnly;
import io.opencelium.core.config.ApiDocs;
import io.opencelium.core.config.ApiPath;
import io.opencelium.core.config.ApiProblem;
import io.opencelium.core.workflow.shared.BodyReader;
import io.opencelium.core.workflow.shared.BodyResult;
import io.opencelium.core.workflow.shared.CheckResponse;
import io.opencelium.core.workflow.shared.WorkflowBody;
import io.opencelium.core.workflow.shared.WorkflowError;
import io.opencelium.core.workflow.shared.WorkflowForm;
import io.opencelium.core.workflow.shared.WorkflowResponse;

/**
 * The endpoints of the make and of the read of a workflow. Each makes 1 call of {@link WorkflowService}, which holds the
 * rules, and changes the result into a response. The make needs the permission rule "member", and it refuses a sender
 * that was deleted after its login as a request without a valid token. For the read, a session JWT is sufficient.
 * <p>
 * An unexpected error gets the error {@code make-failed} or {@code read-failed}. The log line and the response name no
 * value of the workflow, because the text of an exception can hold one, for example the text of a stored workflow that
 * Spring Data cannot read: the log line holds only the class of the exception. A connection that fails during the read
 * of the body is no error of the make, so the servlet container handles it.
 */
@RestController
@Tag(name = "Workflows", description = "The workflows of an OpenCelium user: the nodes, their order and the layout.")
class WorkflowController {

	private static final String PATH = ApiPath.PREFIX + "/workflows";

	private static final Log log = LogFactory.getLog(WorkflowController.class);

	private final WorkflowService workflows;

	WorkflowController(WorkflowService workflows) {
		this.workflows = workflows;
	}

	/**
	 * @param contentType   the media type of the body; {@code null} for a request without it
	 * @param contentLength the length of the body in bytes; {@code null} for a body in chunks
	 * @param body          the body of the request, which {@link BodyReader} reads up to its size limit
	 * @throws IOException when the connection to the HTTP client fails during the read of the body
	 */
	@MemberOnly
	@PostMapping(PATH)
	@Operation(summary = "Make a workflow",
			description = "Makes a workflow with a name and a draft. The OpenCelium user is its owner, and only the owner"
					+ " and the tenant admin have access to it. The response is the read form of the new workflow, with"
					+ " the revision number 1 in the header ETag. The OpenCelium user needs the access level execute on"
					+ " the connector of each node. Core keeps the nodes and their order as the body gives them, and it"
					+ " compares no node with an invoker. A workflow with an error keeps nothing. A sender that was"
					+ " deleted after its login gets the answer to a request without a valid token.",
			requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
					description = "The workflow, at most " + WorkflowBody.MAX_BYTES + " bytes.",
					content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
							schema = @Schema(implementation = WorkflowForm.class))))
	@ApiResponse(responseCode = "201", description = "The read form of the new workflow. The header ETag is its revision"
			+ " number \"1\".",
			content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
					schema = @Schema(implementation = WorkflowResponse.class)))
	@ApiResponse(responseCode = "400", description = "invalid-workflow: the workflow has an error. The fields errors and"
			+ " warnings name each error and each warning, the same as the check of the workflow. invalid-workflow-body:"
			+ " the body is not exactly 1 JSON object, or an object in it has the same key 2 times, or it is above a limit"
			+ " of the JSON reader: 500 levels, a key of 50,000 characters, a number of 1,000 characters.",
			content = @Content(mediaType = ApiDocs.PROBLEM_JSON,
					schema = @Schema(allOf = { ApiProblem.class, CheckResponse.class })))
	@ApiResponse(responseCode = "409", description = "workflow-name-in-use: the OpenCelium user has a workflow with the"
			+ " workflow name. The comparison is not case-sensitive.")
	@ApiResponse(responseCode = "413", description = "body-too-large: the body is larger than " + WorkflowBody.MAX_BYTES
			+ " bytes, or the workflow is too large for the database. The database needs more bytes than the JSON text for"
			+ " some values, for example for a long list of small numbers.")
	@ApiResponse(responseCode = "415", description = "unsupported-media-type: the media type is not"
			+ " application/json.")
	@ApiResponse(responseCode = "500", description = "make-failed: the make ended with an unexpected error. Core can"
			+ " have kept the workflow, or not.")
	ResponseEntity<?> make(@AuthenticationPrincipal UserPrincipal principal,
			@Parameter(hidden = true) @RequestHeader(name = HttpHeaders.CONTENT_TYPE, required = false) String contentType,
			@Parameter(hidden = true) @RequestHeader(name = HttpHeaders.CONTENT_LENGTH, required = false) Long contentLength,
			@Parameter(hidden = true) InputStream body) throws IOException {
		try {
			return switch (BodyReader.readRequest(contentType, contentLength, body)) {
				case BodyResult.Refused refused -> refused.error().response();
				case BodyResult.Read read -> responseOf(workflows.make(principal, read.body()));
			};
		}
		catch (RuntimeException failure) {
			log.error("The make of a workflow failed with an exception of the class " + failure.getClass().getName()
					+ ".");
			return WorkflowError.MAKE_FAILED.response();
		}
	}

	/** The security filter chain answers a sender that was deleted after its login and a refused access level. */
	@GetMapping(PATH + "/{key}")
	@Operation(summary = "Read a workflow",
			description = "Gives the read form of the workflow to its owner and to the tenant admin. The draft has the"
					+ " nodes, the order and the layout with each key and each value of the save. The field warnings gives"
					+ " the warnings of the workflow at the time of the read, also a warning for each node with a"
					+ " connector on which the OpenCelium user does not have the access level execute. The header ETag is"
					+ " the revision number of the workflow, for example \"1\".")
	@ApiResponse(responseCode = "200", description = "The read form of the workflow. The header ETag is its revision"
			+ " number.",
			content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
					schema = @Schema(implementation = WorkflowResponse.class)))
	@ApiResponse(responseCode = "404", description = "workflow-not-found: no workflow has the key, or the OpenCelium user"
			+ " has no access to it.")
	@ApiResponse(responseCode = "500", description = "read-failed: the read ended with an unexpected error.")
	ResponseEntity<?> read(@AuthenticationPrincipal UserPrincipal principal,
			@Parameter(description = "The workflow key.") @PathVariable String key) {
		try {
			return workflows.read(principal, key)
				.<ResponseEntity<?>>map(found -> WorkflowResponse.of(HttpStatus.OK, found))
				.orElseGet(WorkflowError.NOT_FOUND::response);
		}
		catch (AuthenticationException | AccessDeniedException refused) {
			throw refused;
		}
		catch (RuntimeException failure) {
			log.error("The read of a workflow failed with an exception of the class " + failure.getClass().getName()
					+ ".");
			return WorkflowError.READ_FAILED.response();
		}
	}

	private static ResponseEntity<?> responseOf(MakeResult result) {
		return switch (result) {
			case MakeResult.Made made -> WorkflowResponse.of(HttpStatus.CREATED, made.workflow());
			case MakeResult.Invalid invalid ->
				WorkflowError.INVALID_WORKFLOW.responseWith(invalid.check().toResponse());
			case MakeResult.TooLarge _ -> WorkflowError.BODY_TOO_LARGE.response();
			case MakeResult.NameInUse _ -> WorkflowError.NAME_IN_USE.response();
		};
	}

}
