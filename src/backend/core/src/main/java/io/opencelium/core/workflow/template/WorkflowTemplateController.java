package io.opencelium.core.workflow.template;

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
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import io.opencelium.core.auth.InUserLine;
import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.authz.MemberOnly;
import io.opencelium.core.config.ApiDocs;
import io.opencelium.core.config.ApiPath;
import io.opencelium.core.config.ApiProblem;
import io.opencelium.core.workflow.shared.BodyReader;
import io.opencelium.core.workflow.shared.BodyResult;
import io.opencelium.core.workflow.shared.CheckResponse;
import io.opencelium.core.workflow.shared.ScriptsBusyException;
import io.opencelium.core.workflow.shared.WorkflowBody;
import io.opencelium.core.workflow.shared.WorkflowError;

@RestController
@Tag(name = "Workflow templates", description = "The workflow templates of an OpenCelium user: the content of a workflow"
		+ " with a named place for each connector.")
class WorkflowTemplateController {

	private static final String PATH = ApiPath.PREFIX + "/workflow-templates";

	/// Only the class of an exception goes to the log: its text can hold a value of the workflow template.
	private static final Log log = LogFactory.getLog(WorkflowTemplateController.class);

	private final WorkflowTemplateService templates;

	WorkflowTemplateController(WorkflowTemplateService templates) {
		this.templates = templates;
	}

	@MemberOnly
	@InUserLine
	@PostMapping(PATH)
	@Operation(summary = "Make a workflow template",
			description = "Makes a workflow template from the draft of a workflow, on which the OpenCelium user needs the"
					+ " access level view. The user is the owner of the workflow template, and only the owner and the tenant"
					+ " admin have access to it. Each connector key of the draft becomes the name of a place, and the place"
					+ " keeps the invoker name of its connector when the user has the access level view on the connector and"
					+ " on the invoker. The workflow template keeps no setting, no connector key, no value of a connector, no"
					+ " schedule, no webhook and no ACL entry. It keeps the names of the global variables in the references"
					+ " of the nodes. Core examines the draft with the rules of a save that need no connector and no global"
					+ " variable, also for a stored workflow. The workflow stays as it is, and each make gives another"
					+ " workflow template. A sender that was deleted after its login gets the answer to a request without a"
					+ " valid token.",
			requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
					description = "The workflow template to make, at most " + WorkflowBody.MAX_BYTES + " bytes.",
					content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
							schema = @Schema(implementation = TemplateMakeForm.class))))
	@ApiResponse(responseCode = "201", description = "The read form of the new workflow template. The header ETag is its"
			+ " revision number \"1\".",
			content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
					schema = @Schema(implementation = WorkflowTemplateResponse.class)))
	@ApiResponse(responseCode = "400", description = "invalid-workflow-template: the body, or the draft of the workflow,"
			+ " has an error. The field errors names each error with its path. invalid-workflow-body: the body is not"
			+ " exactly 1 JSON object, or " + WorkflowError.READER_REFUSAL_TEXT,
			content = @Content(mediaType = ApiDocs.PROBLEM_JSON,
					schema = @Schema(allOf = { ApiProblem.class, CheckResponse.class })))
	@ApiResponse(responseCode = "404", description = "workflow-not-found: no workflow has the key of the field workflow,"
			+ " or the OpenCelium user has no access to it.")
	@ApiResponse(responseCode = "409", description = "workflow-template-name-in-use: the OpenCelium user has a workflow"
			+ " template with the name. The comparison is not case-sensitive.")
	@ApiResponse(responseCode = "413", description = "body-too-large: the body is larger than " + WorkflowBody.MAX_BYTES
			+ " bytes, or the template file of the workflow template is larger than " + TemplateContent.MAX_FILE_BYTES
			+ " bytes, or the workflow template is too large for the database.")
	@ApiResponse(responseCode = "415", description = "unsupported-media-type: the media type is not"
			+ " application/json.")
	@ApiResponse(responseCode = "500", description = "make-failed: the make ended with an unexpected error. Core can"
			+ " have kept the workflow template, or not.")
	@ApiResponse(responseCode = "503", description = "scripts-busy: core examines the code of only a few scripts at the"
			+ " same time. The scripts of the workflow waited longer than 5 seconds together. Core keeps nothing. Try"
			+ " again later. " + WorkflowError.BUSY_TEXT)
	ResponseEntity<?> make(@AuthenticationPrincipal UserPrincipal principal,
			@Parameter(hidden = true)
			@RequestHeader(name = HttpHeaders.CONTENT_TYPE, required = false) @Nullable String contentType,
			@Parameter(hidden = true)
			@RequestHeader(name = HttpHeaders.CONTENT_LENGTH, required = false) @Nullable Long contentLength,
			@Parameter(hidden = true) InputStream body) throws IOException {
		try {
			return switch (BodyReader.readRequest(contentType, contentLength, body)) {
				case BodyResult.Refused refused -> refused.error().response();
				case BodyResult.Read read -> responseOf(templates.make(principal, read.body()));
			};
		}
		catch (ScriptsBusyException _) {
			return WorkflowError.SCRIPTS_BUSY.response();
		}
		catch (RuntimeException failure) {
			log.error("The make of a workflow template failed with an exception of the class "
					+ failure.getClass().getName() + ".");
			return WorkflowError.MAKE_FAILED.response();
		}
	}

	@InUserLine
	@GetMapping(PATH + "/{key}")
	@Operation(summary = "Read a workflow template",
			description = "Gives the read form of the workflow template to its owner and to the tenant admin. A later"
					+ " change or delete of the workflow does not change it. The header ETag is the revision number of the"
					+ " workflow template, for example \"1\".")
	@ApiResponse(responseCode = "200", description = "The read form of the workflow template. The header ETag is its"
			+ " revision number.",
			content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
					schema = @Schema(implementation = WorkflowTemplateResponse.class)))
	@ApiResponse(responseCode = "404", description = "workflow-template-not-found: no workflow template has the key, or"
			+ " the OpenCelium user has no access to it.")
	@ApiResponse(responseCode = "500", description = "read-failed: the read ended with an unexpected error.")
	@ApiResponse(responseCode = "503", description = WorkflowError.BUSY_TEXT)
	ResponseEntity<?> read(@AuthenticationPrincipal UserPrincipal principal,
			@Parameter(description = "The template key.") @PathVariable String key) {
		try {
			return templates.read(principal, key)
				.<ResponseEntity<?>>map(found -> WorkflowTemplateResponse.of(HttpStatus.OK, found))
				.orElseGet(WorkflowError.TEMPLATE_NOT_FOUND::response);
		}
		catch (RuntimeException failure) {
			// No refusal of the access control comes here: view is the lowest access level.
			log.error("The read of a workflow template failed with an exception of the class "
					+ failure.getClass().getName() + ".");
			return WorkflowError.READ_FAILED.response();
		}
	}

	private static ResponseEntity<?> responseOf(TemplateMakeResult result) {
		return switch (result) {
			case TemplateMakeResult.Made made -> WorkflowTemplateResponse.of(HttpStatus.CREATED, made.template());
			case TemplateMakeResult.Invalid invalid ->
				WorkflowError.INVALID_WORKFLOW_TEMPLATE.responseWith(invalid.check());
			case TemplateMakeResult.WorkflowNotFound _ -> WorkflowError.NOT_FOUND.response();
			case TemplateMakeResult.TooLarge _ -> WorkflowError.BODY_TOO_LARGE.response();
			case TemplateMakeResult.NameInUse _ -> WorkflowError.TEMPLATE_NAME_IN_USE.response();
		};
	}

}
