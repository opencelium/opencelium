package io.opencelium.core.workflow.template;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.function.Function;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.jspecify.annotations.Nullable;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.ContentDisposition;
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
import tools.jackson.databind.json.JsonMapper;

import io.opencelium.core.auth.InUserLine;
import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.authz.MemberOnly;
import io.opencelium.core.config.ApiDocs;
import io.opencelium.core.config.ApiPath;
import io.opencelium.core.config.ApiProblem;
import io.opencelium.core.config.DownloadFileNames;
import io.opencelium.core.workflow.shared.BodyReader;
import io.opencelium.core.workflow.shared.BodyResult;
import io.opencelium.core.workflow.shared.CheckResponse;
import io.opencelium.core.workflow.shared.ScriptsBusyException;
import io.opencelium.core.workflow.shared.WorkflowBody;
import io.opencelium.core.workflow.shared.WorkflowError;
import io.opencelium.core.workflow.shared.WorkflowResponse;
import io.opencelium.core.workflow.store.MakeResult;

@RestController
@Tag(name = "Workflow templates", description = "The workflow templates of an OpenCelium user: the content of a workflow"
		+ " with a named place for each connector.")
class WorkflowTemplateController {

	private static final String PATH = ApiPath.PREFIX + "/workflow-templates";

	private static final String FILE_EXTENSION = ".json";

	private static final String TEMPLATE_FILE_DESCRIPTION = "The template file: a JSON object with the fields format,"
			+ " name, description, connectors and draft.";

	/// Only the class of an exception goes to the log: its text can hold a value of the workflow template.
	private static final Log log = LogFactory.getLog(WorkflowTemplateController.class);

	private final WorkflowTemplateService templates;

	private final JsonMapper json;

	WorkflowTemplateController(WorkflowTemplateService templates, JsonMapper json) {
		this.templates = templates;
		this.json = json;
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
					+ " variable, also for a stored workflow. The response has a warning for each name of a credential with a"
					+ " typed value. The workflow stays as it is, and each make gives another workflow"
					+ " template. A sender that was deleted after its login gets the answer to a request without a valid"
					+ " token.",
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
			+ " bytes, or the template file of the workflow template is larger than " + TemplateFile.MAX_BYTES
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
		return answerTo("make of a workflow template", WorkflowError.MAKE_FAILED, WorkflowBody.MAX_BYTES, contentType,
				contentLength, body, read -> responseOf(templates.make(principal, read)));
	}

	@InUserLine
	@PostMapping(PATH + "/download")
	@Operation(summary = "Download a template file of a workflow",
			description = "Gives the template file of a workflow, on which the OpenCelium user needs the access level view,"
					+ " as an attachment. Core keeps no workflow template, and the user needs no role. The body and the"
					+ " rules are those of the make of a workflow template, but a name in use is not an error. A template"
					+ " file has no place for a warning, so a typed value under the name of a credential refuses the download,"
					+ " if the body does not have acceptWarnings true. The errors of the content come first."
					+ " The file name is the name with the extension .json, and each character \\ / : * ? \" < > | and a"
					+ " dot at the start of the name become _.",
			requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
					description = "The workflow of the file, at most " + WorkflowBody.MAX_BYTES + " bytes.",
					content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
							schema = @Schema(implementation = TemplateDownloadForm.class))))
	@ApiResponse(responseCode = "200", description = "The template file, with the header Content-Disposition.",
			content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(type = "string",
					format = "binary", description = TEMPLATE_FILE_DESCRIPTION)))
	@ApiResponse(responseCode = "400", description = "invalid-workflow-template: the body, or the draft of the workflow,"
			+ " has an error. The field errors names each error with its path. possible-credential: the draft has a typed"
			+ " value under the name of a credential, and the body does not have acceptWarnings true. The field"
			+ " warnings names each one. invalid-workflow-body: the body is not exactly 1 JSON object, or "
			+ WorkflowError.READER_REFUSAL_TEXT,
			content = @Content(mediaType = ApiDocs.PROBLEM_JSON,
					schema = @Schema(allOf = { ApiProblem.class, CheckResponse.class })))
	@ApiResponse(responseCode = "404", description = "workflow-not-found: no workflow has the key of the field workflow,"
			+ " or the OpenCelium user has no access to it.")
	@ApiResponse(responseCode = "413", description = "body-too-large: the body is larger than " + WorkflowBody.MAX_BYTES
			+ " bytes, or the template file is larger than " + TemplateFile.MAX_BYTES + " bytes.")
	@ApiResponse(responseCode = "415", description = "unsupported-media-type: the media type is not"
			+ " application/json.")
	@ApiResponse(responseCode = "500", description = "read-failed: the download ended with an unexpected error.")
	@ApiResponse(responseCode = "503", description = "scripts-busy: core examines the code of only a few scripts at the"
			+ " same time. The scripts of the workflow waited longer than 5 seconds together. Try again later. "
			+ WorkflowError.BUSY_TEXT)
	ResponseEntity<?> downloadDirectly(@AuthenticationPrincipal UserPrincipal principal,
			@Parameter(hidden = true)
			@RequestHeader(name = HttpHeaders.CONTENT_TYPE, required = false) @Nullable String contentType,
			@Parameter(hidden = true)
			@RequestHeader(name = HttpHeaders.CONTENT_LENGTH, required = false) @Nullable Long contentLength,
			@Parameter(hidden = true) InputStream body) throws IOException {
		return answerTo("direct download of a template file", WorkflowError.READ_FAILED, WorkflowBody.MAX_BYTES,
				contentType, contentLength, body, read -> responseOf(templates.downloadDirectly(principal, read)));
	}

	@MemberOnly
	@InUserLine
	@PostMapping(PATH + "/upload")
	@Operation(summary = "Upload a template file",
			description = "Makes a workflow template from a template file, which is the body. The user is the owner of the"
					+ " workflow template, and only the owner and the tenant admin have access to it. Core examines the"
					+ " field format first. Then it examines the other fields, and the draft with the rules of a save that"
					+ " need no connector and no global variable. A connector of a node must be a place of the field"
					+ " connectors, and each place needs a node. A refused request keeps nothing. The response has a warning"
					+ " for each name of a credential with a typed value. Core adds no number to a name in use. A sender"
					+ " that was deleted after its login gets the answer to a request without a valid token.",
			requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
					description = "The template file, at most " + TemplateFile.MAX_BYTES + " bytes.",
					content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
							schema = @Schema(implementation = TemplateFileForm.class))))
	@ApiResponse(responseCode = "201", description = "The read form of the new workflow template. The header ETag is its"
			+ " revision number \"1\".",
			content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
					schema = @Schema(implementation = WorkflowTemplateResponse.class)))
	@ApiResponse(responseCode = "400", description = "unknown-template-format: the field format of the template file is"
			+ " not the number 1, or the file does not have the field. invalid-workflow-template: the template file has an"
			+ " error. The field errors names each error with its path. invalid-workflow-body: the body is not exactly 1"
			+ " JSON object, or " + WorkflowError.READER_REFUSAL_TEXT,
			content = @Content(mediaType = ApiDocs.PROBLEM_JSON,
					schema = @Schema(allOf = { ApiProblem.class, CheckResponse.class })))
	@ApiResponse(responseCode = "409", description = "workflow-template-name-in-use: the OpenCelium user has a workflow"
			+ " template with the name. The comparison is not case-sensitive.")
	@ApiResponse(responseCode = "413", description = "body-too-large: the body, or the template file of the workflow"
			+ " template, is larger than " + TemplateFile.MAX_BYTES + " bytes, or the workflow template is too large for"
			+ " the database.")
	@ApiResponse(responseCode = "415", description = "unsupported-media-type: the media type is not"
			+ " application/json.")
	@ApiResponse(responseCode = "500", description = "make-failed: the upload ended with an unexpected error. Core can"
			+ " have kept the workflow template, or not.")
	@ApiResponse(responseCode = "503", description = "scripts-busy: core examines the code of only a few scripts at the"
			+ " same time. The scripts of the template file waited longer than 5 seconds together. Core keeps nothing. Try"
			+ " again later. " + WorkflowError.BUSY_TEXT)
	ResponseEntity<?> upload(@AuthenticationPrincipal UserPrincipal principal,
			@Parameter(hidden = true)
			@RequestHeader(name = HttpHeaders.CONTENT_TYPE, required = false) @Nullable String contentType,
			@Parameter(hidden = true)
			@RequestHeader(name = HttpHeaders.CONTENT_LENGTH, required = false) @Nullable Long contentLength,
			@Parameter(hidden = true) InputStream body) throws IOException {
		return answerTo("upload of a template file", WorkflowError.MAKE_FAILED, TemplateFile.MAX_BYTES, contentType,
				contentLength, body, read -> responseOf(templates.upload(principal, read)));
	}

	@InUserLine
	@GetMapping(PATH + "/{key}/file")
	@Operation(summary = "Download the template file of a workflow template",
			description = "Gives the template file of a workflow template to its owner and to the tenant admin, as an"
					+ " attachment. The file name is the name of the workflow template with the extension .json, and each"
					+ " character \\ / : * ? \" < > | and a dot at the start of the name become _. The file holds each typed"
					+ " value of the nodes, also a typed credential.")
	@ApiResponse(responseCode = "200", description = "The template file, with the header Content-Disposition.",
			content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(type = "string",
					format = "binary", description = TEMPLATE_FILE_DESCRIPTION)))
	@ApiResponse(responseCode = "404", description = "workflow-template-not-found: no workflow template has the key, or"
			+ " the OpenCelium user has no access to it.")
	@ApiResponse(responseCode = "500", description = "read-failed: the download ended with an unexpected error.")
	@ApiResponse(responseCode = "503", description = WorkflowError.BUSY_TEXT)
	ResponseEntity<?> download(@AuthenticationPrincipal UserPrincipal principal,
			@Parameter(description = "The template key.") @PathVariable String key) {
		try {
			return templates.file(principal, key)
				.<ResponseEntity<?>>map(this::attachmentOf)
				.orElseGet(WorkflowError.TEMPLATE_NOT_FOUND::response);
		}
		catch (RuntimeException failure) {
			log.error("The download of a template file failed with an exception of the class "
					+ failure.getClass().getName() + ".");
			return WorkflowError.READ_FAILED.response();
		}
	}

	@MemberOnly
	@InUserLine
	@PostMapping(PATH + "/{key}/workflows")
	@Operation(summary = "Make a workflow from a workflow template",
			description = "Makes a new workflow from the content of a workflow template, on which the OpenCelium user needs"
					+ " the access level view. Only the owner and the tenant admin have it. The user is the owner of the new"
					+ " workflow, and each node with a place gets the connector of the body for this place. First core"
					+ " examines the field connectors, and its errors come alone. Then it examines the other fields of the"
					+ " body, and then the new workflow with each rule of the make of a workflow. The response is the same as"
					+ " for that make. A new workflow has no choice in its settings, so the defaults apply. The workflow"
					+ " template stays as it is, and each use gives another workflow. A sender that was deleted after its"
					+ " login gets the answer to a request without a valid token.",
			requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
					description = "The new workflow and its connectors, at most " + WorkflowBody.MAX_BYTES + " bytes.",
					content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
							schema = @Schema(implementation = TemplateUseForm.class))))
	@ApiResponse(responseCode = "201", description = "The read form of the new workflow. The header ETag is its revision"
			+ " number \"1\".",
			content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
					schema = @Schema(implementation = WorkflowResponse.class)))
	@ApiResponse(responseCode = "400", description = "invalid-workflow: the body, or the new workflow, has an error. The"
			+ " fields errors and warnings name each error and each warning. invalid-workflow-body: the body is not"
			+ " exactly 1 JSON object, or " + WorkflowError.READER_REFUSAL_TEXT,
			content = @Content(mediaType = ApiDocs.PROBLEM_JSON,
					schema = @Schema(allOf = { ApiProblem.class, CheckResponse.class })))
	@ApiResponse(responseCode = "404", description = "workflow-template-not-found: no workflow template has the key, or"
			+ " the OpenCelium user has no access to it.")
	@ApiResponse(responseCode = "409", description = "workflow-name-in-use: the OpenCelium user has a workflow with the"
			+ " workflow name. The comparison is not case-sensitive.")
	@ApiResponse(responseCode = "413", description = "body-too-large: the body or the new workflow is larger than "
			+ WorkflowBody.MAX_BYTES + " bytes, or the new workflow is too large for the database.")
	@ApiResponse(responseCode = "415", description = "unsupported-media-type: the media type is not"
			+ " application/json.")
	@ApiResponse(responseCode = "500", description = "make-failed: the use ended with an unexpected error. Core can have"
			+ " kept the workflow, or not.")
	@ApiResponse(responseCode = "503", description = "scripts-busy: core examines the code of only a few scripts at the"
			+ " same time. The scripts of the new workflow waited longer than 5 seconds together. Core keeps nothing. Try"
			+ " again later. " + WorkflowError.BUSY_TEXT)
	ResponseEntity<?> use(@AuthenticationPrincipal UserPrincipal principal,
			@Parameter(description = "The template key.") @PathVariable String key,
			@Parameter(hidden = true)
			@RequestHeader(name = HttpHeaders.CONTENT_TYPE, required = false) @Nullable String contentType,
			@Parameter(hidden = true)
			@RequestHeader(name = HttpHeaders.CONTENT_LENGTH, required = false) @Nullable Long contentLength,
			@Parameter(hidden = true) InputStream body) throws IOException {
		return answerTo("use of a workflow template", WorkflowError.MAKE_FAILED, WorkflowBody.MAX_BYTES, contentType,
				contentLength, body, read -> templates.use(principal, key, read)
					.<ResponseEntity<?>>map(WorkflowTemplateController::responseOf)
					.orElseGet(WorkflowError.TEMPLATE_NOT_FOUND::response));
	}

	@InUserLine
	@GetMapping(PATH + "/{key}")
	@Operation(summary = "Read a workflow template",
			description = "Gives the read form of the workflow template to its owner and to the tenant admin, with a"
					+ " warning for each name of a credential with a typed value. A later change or delete of"
					+ " the workflow does not change it. The header ETag is the revision number of the workflow template, for"
					+ " example \"1\".")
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

	private static ResponseEntity<?> answerTo(String request, WorkflowError failed, int maxBytes,
			@Nullable String contentType, @Nullable Long contentLength, InputStream body,
			Function<WorkflowBody, ResponseEntity<?>> answer) throws IOException {
		try {
			return switch (BodyReader.readRequest(contentType, contentLength, body, maxBytes)) {
				case BodyResult.Refused refused -> refused.error().response();
				case BodyResult.Read read -> answer.apply(read.body());
			};
		}
		catch (ScriptsBusyException _) {
			return WorkflowError.SCRIPTS_BUSY.response();
		}
		catch (RuntimeException failure) {
			log.error("The " + request + " failed with an exception of the class " + failure.getClass().getName() + ".");
			return failed.response();
		}
	}

	private static ResponseEntity<?> responseOf(TemplateUploadResult result) {
		return switch (result) {
			case TemplateUploadResult.UnknownFormat _ -> WorkflowError.UNKNOWN_TEMPLATE_FORMAT.response();
			case TemplateMakeResult made -> responseOf(made);
		};
	}

	private static ResponseEntity<?> responseOf(TemplateMakeResult result) {
		return switch (result) {
			case TemplateMakeResult.Made made -> WorkflowTemplateResponse.of(HttpStatus.CREATED, made.template());
			case TemplateMakeResult.NameInUse _ -> WorkflowError.TEMPLATE_NAME_IN_USE.response();
			case TemplateRefusal refusal -> responseOf(refusal);
		};
	}

	private ResponseEntity<?> responseOf(TemplateDownloadResult result) {
		return switch (result) {
			case TemplateDownloadResult.Downloaded downloaded -> attachmentOf(downloaded.file());
			case TemplateDownloadResult.PossibleCredential possible ->
				WorkflowError.POSSIBLE_CREDENTIAL.responseWith(possible.check());
			case TemplateRefusal refusal -> responseOf(refusal);
		};
	}

	private static ResponseEntity<?> responseOf(TemplateRefusal refusal) {
		return switch (refusal) {
			case TemplateRefusal.Invalid invalid ->
				WorkflowError.INVALID_WORKFLOW_TEMPLATE.responseWith(invalid.check());
			case TemplateRefusal.WorkflowNotFound _ -> WorkflowError.NOT_FOUND.response();
			case TemplateRefusal.TooLarge _ -> WorkflowError.BODY_TOO_LARGE.response();
		};
	}

	/// A stream and not an object: Spring writes the body of a response to the log, and a value of the file can be a
	/// credential.
	private ResponseEntity<InputStreamResource> attachmentOf(TemplateFile file) {
		byte[] content = json.writeValueAsBytes(file.toFields());
		ContentDisposition disposition = ContentDisposition.attachment()
			.filename(DownloadFileNames.fileName(file.name(), FILE_EXTENSION), StandardCharsets.UTF_8)
			.build();
		return ResponseEntity.ok()
			.header(HttpHeaders.CONTENT_DISPOSITION, disposition.toString())
			.contentType(MediaType.APPLICATION_JSON)
			.contentLength(content.length)
			.body(new InputStreamResource(new ByteArrayInputStream(content), "template file"));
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
