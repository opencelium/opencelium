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
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import io.opencelium.core.auth.InUserLine;
import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.config.ApiPath;
import io.opencelium.core.workflow.shared.BodyReader;
import io.opencelium.core.workflow.shared.BodyResult;
import io.opencelium.core.workflow.shared.CheckResponse;
import io.opencelium.core.workflow.shared.ScriptsBusyException;
import io.opencelium.core.workflow.shared.WorkflowBody;
import io.opencelium.core.workflow.shared.WorkflowError;
import io.opencelium.core.workflow.shared.WorkflowForm;
import io.opencelium.core.workflow.store.WorkflowService;

/**
 * The check endpoint of a workflow. The body of the request is the workflow, and the response has the status code 200
 * and each error and each warning of the workflow, also for a workflow with errors. {@link WorkflowService} examines the
 * workflow for the sender: as a make does, or as a change does when the body has the key of a stored workflow. The sender
 * then needs the access level {@code edit} on that workflow, as for the change. A key of no workflow and the key of a
 * workflow without access for the sender get the same status code 404. The key is in the body, so an error in the form of
 * the body comes before the access. A session JWT is sufficient, without a role. Core keeps nothing, so it does not
 * examine if the database still holds the sender.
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
	 * @param principal     the sender of the request, whose access level on the connector and on the global variables of
	 *                      each node counts
	 * @param contentType   the media type of the body; {@code null} for a request without it
	 * @param contentLength the length of the body in bytes; {@code null} for a body in chunks
	 * @param body          the body of the request, the workflow
	 */
	@InUserLine
	@PostMapping(PATH)
	@Operation(summary = "Check a workflow",
			description = "The body is a workflow, as an HTTP client sends it for a make. The response names each error"
					+ " of its fields, of its settings, of the fields of its nodes, of the order of its nodes, of the"
					+ " requests, the scripts, the expressions and the references of its nodes and of the limits of its"
					+ " draft."
					+ " A node with a connector on which the"
					+ " OpenCelium user does not have the access level execute is also an error. The same applies to an"
					+ " expression with a placeholder that names no public item of the connector of its node, to a node"
					+ " that names a global variable without that access level or an unknown global variable, to a global"
					+ " variable whose workflow limit does not have the workflow, and to a secret global variable at a place"
					+ " or for an address that is not permitted. A reference that reads the headers of a request with a"
					+ " secret global variable is an error too, and also a setting above an admin limit. The code of a"
					+ " script gets a check of its syntax and does not run. In an installation without a script service, as"
					+ " in the cloud mode, each new or changed script is an error. Without the"
					+ " field key, no workflow limit has the workflow. The response also gives a warning for each if,"
					+ " each loop and each branch of a parallel without a node, for a reference whose path finds nothing in"
					+ " the value of its global variable, for the start of a reference in the code of a script, for a"
					+ " placeholder outside an expression in an input of a script of an operation node, for a"
					+ " header Authorization, Proxy-Authorization or Cookie with a global variable that is not secret, and"
					+ " for a header Content-Type with another format than the field contentType of its node. A"
					+ " workflow with errors also gets the status code 200. Core saves nothing. The field key is optional."
					+ " With the key of a stored workflow, core examines the body as a change of that workflow and compares"
					+ " the settings and the nodes with it. A setting without a change gives only a warning when it is"
					+ " above an admin limit. A node without a change gives only a warning for its connector, for its"
					+ " placeholders and for its global variables, but an error for a reference to the headers of a request"
					+ " with a secret. The code of a script in a node without a change gets no check. A node has a change when"
					+ " a field other than its name differs. But for an OpenCelium"
					+ " user who is not the owner and who changes the order, or adds, changes or removes a node, a connector"
					+ " or a global variable without the access level execute is an error of each node, also of a node"
					+ " without a change. The OpenCelium user needs the access level edit on the workflow of the key. The"
					+ " value null is no key. Each other value that is not the key of a workflow to which the OpenCelium"
					+ " user has access, also a value that is not a text, gets 404.",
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
	@ApiResponse(responseCode = "403", description = "access-denied: the body has the field key, and the OpenCelium user"
			+ " has an access level below edit on the workflow.")
	@ApiResponse(responseCode = "404", description = "workflow-not-found: the body has the field key, and no workflow"
			+ " has that key, or the OpenCelium user has no access to the workflow.")
	@ApiResponse(responseCode = "413", description = "body-too-large: the body is larger than " + WorkflowBody.MAX_BYTES
			+ " bytes.")
	@ApiResponse(responseCode = "415", description = "unsupported-media-type: the media type is not"
			+ " application/json.")
	@ApiResponse(responseCode = "500", description = "check-failed: the check ended with an unexpected error.")
	@ApiResponse(responseCode = "503", description = "scripts-busy: core examines the code of only a few scripts at the"
			+ " same time. The scripts of the body waited longer than 5 seconds together. Try again later. "
			+ WorkflowError.BUSY_TEXT)
	ResponseEntity<?> check(@AuthenticationPrincipal UserPrincipal principal,
			@Parameter(hidden = true) @RequestHeader(name = HttpHeaders.CONTENT_TYPE, required = false) String contentType,
			@Parameter(hidden = true) @RequestHeader(name = HttpHeaders.CONTENT_LENGTH, required = false) Long contentLength,
			@Parameter(hidden = true) InputStream body) throws IOException {
		return switch (BodyReader.readRequest(contentType, contentLength, body)) {
			case BodyResult.Refused refused -> refused.error().response();
			case BodyResult.Read read -> workflows.check(principal, read.body())
				.<ResponseEntity<?>>map(ResponseEntity::ok)
				.orElseGet(WorkflowError.NOT_FOUND::response);
		};
	}

	/**
	 * A refusal of the access control, for example of an access level that is too low, is no error of the check. The method
	 * throws the refusal again, so that {@link #checkFailed} does not take it and the security filter chain answers it.
	 */
	@ExceptionHandler({ AuthenticationException.class, AccessDeniedException.class })
	void refusedByTheAccessControl(RuntimeException refusal) {
		throw refusal;
	}

	/** The workflow can be correct, so this is no error of the check and gives no log line. */
	@ExceptionHandler(ScriptsBusyException.class)
	ResponseEntity<ProblemDetail> scriptsBusy() {
		return WorkflowError.SCRIPTS_BUSY.response();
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
