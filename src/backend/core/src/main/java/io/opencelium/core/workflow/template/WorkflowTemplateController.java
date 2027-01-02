package io.opencelium.core.workflow.template;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.function.Function;

import io.swagger.v3.oas.annotations.Hidden;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.media.ArraySchema;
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
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.json.JsonMapper;

import io.opencelium.core.auth.InUserLine;
import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.authz.MemberOnly;
import io.opencelium.core.authz.TenantAdminOnly;
import io.opencelium.core.config.ApiDocs;
import io.opencelium.core.config.ApiPath;
import io.opencelium.core.config.ApiProblem;
import io.opencelium.core.config.DownloadFileNames;
import io.opencelium.core.config.IfMatch;
import io.opencelium.core.workflow.rules.TemplateFileRules;
import io.opencelium.core.workflow.rules.WorkflowRules;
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

	private static final String ALL_TEMPLATES = "all=true";

	private static final int MAX_DELETE_BYTES = 256 * 1024;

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
					+ " access level view. The user is the owner of the workflow template. Until a share, only the owner and"
					+ " the tenant admin have access to it. Each connector key of the draft becomes the name of a place, and"
					+ " the place keeps the invoker name of its connector when the user has the access level view on the"
					+ " connector and on the invoker. The workflow template keeps no setting, no connector key, no value of a"
					+ " connector, no schedule, no webhook and no ACL entry. It keeps the names of the global variables in the"
					+ " references"
					+ " of the nodes. Core examines the draft with the rules of a save that need no connector and no global"
					+ " variable, also for a stored workflow. The response has a warning for each name of a credential with a"
					+ " typed value, and then a warning stop-script for each stop script of the conversion of an old template"
					+ " file. The workflow stays as it is, and each make gives another workflow"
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
			+ " bytes, or the template file of the workflow template is larger than " + TemplateFileRules.MAX_BYTES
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
			+ " bytes, or the template file is larger than " + TemplateFileRules.MAX_BYTES + " bytes.")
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
					+ " workflow template. Until a share, only the owner and the tenant admin have access to it. Core"
					+ " examines the field format first. Then it examines the other fields, and the draft with the rules of a"
					+ " save that need no connector and no global variable. A connector of a node must be a place of the field"
					+ " connectors, and each place needs a node. A refused request keeps nothing. The response has a warning"
					+ " for each name of a credential with a typed value, and then a warning stop-script for each stop script"
					+ " of the conversion of an old template file. Core adds no number to a name in use. The body can"
					+ " also be an old template file of OpenCelium 4.4 or later: a JSON object with the field connection and"
					+ " without the field format. Core makes a template file from it in memory, examines that file with the"
					+ " rules above, and does not keep the old file. The paths of the errors are paths in that template"
					+ " file. The operation nodes and request nodes have the header, the query and the body of the old"
					+ " request. The condition of an old IF becomes an expression in the field condition of the IF node. The"
					+ " old JavaScript code of a field binding becomes a script in its field, and each ref(\"...\") in it"
					+ " becomes an input of the script. The code otherwise stays as it is, and the script gives the value of"
					+ " RESULT_VAR. A step, a value, a condition or a script without an equal part in a workflow becomes a"
					+ " stop script: a script that stands for a part to repair. No run of the workflow starts before the"
					+ " repair. The stop script of a condition, of the items of a LOOP or of a script has the old text or"
					+ " the old code in a comment."
					+ " Each part that a save refuses also becomes a stop script, for example a typed credential in the"
					+ " header Authorization. Where a field accepts no script, a script node with the stop script stands"
					+ " before the node. Between the warnings of the typed values and the warnings stop-script, the response"
					+ " has a warning part-removed for each part that core removed. Core does not keep it, and each later read"
					+ " names each stop script again. A sender that was deleted after its login gets the answer to a request"
					+ " without a valid token.",
			requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
					description = "The template file or the old template file, at most " + TemplateFileRules.MAX_BYTES
							+ " bytes.",
					content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
							schema = @Schema(implementation = TemplateFileForm.class))))
	@ApiResponse(responseCode = "201", description = "The read form of the new workflow template. The header ETag is its"
			+ " revision number \"1\".",
			content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
					schema = @Schema(implementation = WorkflowTemplateResponse.class)))
	@ApiResponse(responseCode = "400", description = "unknown-template-format: the field format of the template file is"
			+ " not the number 1, or the file does not have the field. Or an old template file has no version 4.4 or"
			+ " later. invalid-old-template: the steps of an old template file give no order. An index is missing or"
			+ " incorrect, occurs 2 times, or has no IF or LOOP above it. Or the order has more than "
			+ WorkflowRules.ORDER_MAX_LEVELS + " levels. Or the field connection, a connector in it, a list of steps, a"
			+ " step or the list of the field bindings has an incorrect JSON type. Or a field binding names no known"
			+ " method, or no field of the body of its method. The field index has the index of the step, or null"
			+ " without one. incomplete-old-template: a field binding of an old template file fills a method without a"
			+ " body, or with a body without fields, so the file is not complete. The fields index and step name that"
			+ " method. invalid-workflow-template: the template file has an error. The field errors"
			+ " names each error with its path. invalid-workflow-body: the body is not exactly 1 JSON object, or "
			+ WorkflowError.READER_REFUSAL_TEXT,
			content = @Content(mediaType = ApiDocs.PROBLEM_JSON,
					schema = @Schema(allOf = { ApiProblem.class, CheckResponse.class, OldTemplateProblem.class })))
	@ApiResponse(responseCode = "409", description = "workflow-template-name-in-use: the OpenCelium user has a workflow"
			+ " template with the name. The comparison is not case-sensitive.")
	@ApiResponse(responseCode = "413", description = "body-too-large: the body, or the template file of the workflow"
			+ " template, is larger than " + TemplateFileRules.MAX_BYTES
			+ " bytes, or the workflow template is too large for the database.")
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
		return answerTo("upload of a template file", WorkflowError.MAKE_FAILED, TemplateFileRules.MAX_BYTES,
				contentType, contentLength, body, read -> responseOf(templates.upload(principal, read)));
	}

	@InUserLine
	@GetMapping(PATH + "/{key}/file")
	@Operation(summary = "Download the template file of a workflow template",
			description = "Gives the template file of a workflow template, on which the OpenCelium user needs the access"
					+ " level view, as an attachment. The file name is the name of the workflow template with the extension"
					+ " .json, and each character \\ / : * ? \" < > | and a dot at the start of the name become _. The file"
					+ " holds each typed value of the nodes, also a typed credential.")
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
					+ " the access level view. The user is the owner of the new workflow, and each node with a place gets the"
					+ " connector of the body for this place. First core examines the field connectors, and its errors come"
					+ " alone. Then it examines the other fields of the body, and then the new workflow with each rule of the"
					+ " make of a workflow. The response is the same as for that make. A new workflow has no choice in its"
					+ " settings, so the defaults apply. The workflow"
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
			description = "Gives the read form of the workflow template, on which the OpenCelium user needs the access"
					+ " level view, with the access level of the user in the field access, a warning for each name of a"
					+ " credential with a typed value, and then a warning stop-script for each stop script of the conversion"
					+ " of an old template file. A later change or delete of the workflow does not change it. The header"
					+ " ETag is the revision number of the workflow template, for example \"1\".")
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

	@InUserLine
	@GetMapping(PATH)
	@Operation(summary = "List the workflow templates",
			description = "A JSON array without pages, in the order of the names of the workflow templates, not"
					+ " case-sensitive: 1 entry for each workflow template that the OpenCelium user owns, and for each"
					+ " workflow template with an ACL entry for the user or for each OpenCelium user. The tenant admin gets"
					+ " only the workflow templates that it owns or that are shared with it, and the query parameter all=true"
					+ " gives it each workflow template of the tenant. Workflow templates with names that differ only in upper"
					+ " case and lower case are in the order of the usernames of their owners. An entry has the access level"
					+ " of the OpenCelium user in the field access and no part of the draft.")
	@Parameter(name = "all", in = ParameterIn.QUERY, schema = @Schema(type = "string", allowableValues = "true"),
			description = "With the value true: the list of each workflow template of the tenant, in the same form. Only"
					+ " for the permission rule tenant admin, and another OpenCelium user gets 403 with the error"
					+ " access-denied.")
	@ApiResponse(responseCode = "200", description = "The workflow templates; an empty array when the OpenCelium user has"
			+ " none.",
			content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
					array = @ArraySchema(schema = @Schema(implementation = WorkflowTemplateListEntry.class))))
	@ApiResponse(responseCode = "403", description = "access-denied: the query parameter all=true, and the OpenCelium"
			+ " user does not pass the permission rule tenant admin.")
	@ApiResponse(responseCode = "503", description = WorkflowError.BUSY_TEXT)
	List<WorkflowTemplateListEntry> list(@AuthenticationPrincipal UserPrincipal principal) {
		return templates.list(principal).stream().map(WorkflowTemplateListEntry::of).toList();
	}

	@TenantAdminOnly
	@InUserLine
	@GetMapping(path = PATH, params = ALL_TEMPLATES)
	@Hidden
	List<WorkflowTemplateListEntry> listAll(@AuthenticationPrincipal UserPrincipal principal) {
		return templates.listAll(principal).stream().map(WorkflowTemplateListEntry::of).toList();
	}

	@InUserLine
	@PatchMapping(PATH + "/{key}")
	@Operation(summary = "Change a workflow template",
			description = "Changes the name, the description or the 2 of a workflow template. A field that is not in the"
					+ " body stays as it is, and the description null removes it. A body without a field also gives the next"
					+ " revision number. The content does not change. The OpenCelium user needs the access level edit on the"
					+ " workflow template. Core examines the access first, then the header If-Match, then the body. The"
					+ " response is the read form of the changed workflow template, with the next revision number in the"
					+ " header ETag. Core keeps the full change or nothing." + ApiDocs.DELETED_SENDER,
			requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
					description = "The change, at most " + WorkflowBody.MAX_BYTES + " bytes.",
					content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
							schema = @Schema(implementation = TemplateChangeForm.class))))
	@Parameter(name = HttpHeaders.IF_MATCH, in = ParameterIn.HEADER, required = true,
			schema = @Schema(type = "string"), description = "The revision number that the HTTP client read, as the strong"
					+ " entity tag of the header ETag of the read, for example \"3\". The value * is not permitted.")
	@ApiResponse(responseCode = "200", description = "Core keeps the change: the read form of the changed workflow"
			+ " template. The header ETag is the next revision number.",
			content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
					schema = @Schema(implementation = WorkflowTemplateResponse.class)))
	@ApiResponse(responseCode = "400", description = "invalid-workflow-template: the body has an error. The field errors"
			+ " names each error with its path. invalid-workflow-body: the body is not exactly 1 JSON object, or "
			+ WorkflowError.READER_REFUSAL_TEXT,
			content = @Content(mediaType = ApiDocs.PROBLEM_JSON,
					schema = @Schema(allOf = { ApiProblem.class, CheckResponse.class })))
	@ApiResponse(responseCode = "403", description = "access-denied: the OpenCelium user has an access level below edit on"
			+ " the workflow template." + ApiDocs.INACTIVE_SENDER)
	@ApiResponse(responseCode = "404", description = "workflow-template-not-found: no workflow template has the key, or"
			+ " the OpenCelium user has no access to it.")
	@ApiResponse(responseCode = "409", description = "workflow-template-name-in-use: the owner of the workflow template has"
			+ " another one with the name. The comparison is not case-sensitive. A change of only the case of the own name"
			+ " is permitted.")
	@ApiResponse(responseCode = "412", description = "revision-mismatch: the header If-Match is not the revision number of"
			+ " the workflow template. Another write changed it, or the header is wrong. Read the workflow template again.")
	@ApiResponse(responseCode = "413", description = "body-too-large: the body is larger than " + WorkflowBody.MAX_BYTES
			+ " bytes, or the template file of the changed workflow template is larger than "
			+ TemplateFileRules.MAX_BYTES + " bytes.")
	@ApiResponse(responseCode = "415", description = "unsupported-media-type: the media type is not"
			+ " application/json.")
	@ApiResponse(responseCode = "428", description = "revision-required: the request has no header If-Match, or the header"
			+ " is *.")
	@ApiResponse(responseCode = "500", description = "change-failed: the change ended with an unexpected error. Read the"
			+ " workflow template again to see whether core kept the change.")
	@ApiResponse(responseCode = "503", description = WorkflowError.BUSY_TEXT)
	ResponseEntity<?> change(@AuthenticationPrincipal UserPrincipal principal,
			@Parameter(description = "The template key.") @PathVariable String key,
			@Parameter(hidden = true)
			@RequestHeader(name = HttpHeaders.IF_MATCH, required = false) @Nullable String ifMatch,
			@Parameter(hidden = true)
			@RequestHeader(name = HttpHeaders.CONTENT_TYPE, required = false) @Nullable String contentType,
			@Parameter(hidden = true)
			@RequestHeader(name = HttpHeaders.CONTENT_LENGTH, required = false) @Nullable Long contentLength,
			@Parameter(hidden = true) InputStream body) throws IOException {
		try {
			return responseOf(
					templates.change(principal, key, IfMatch.of(ifMatch), contentType, contentLength, body));
		}
		catch (AuthenticationException | AccessDeniedException refused) {
			throw refused;
		}
		catch (RuntimeException failure) {
			log.error("The change of a workflow template failed with an exception of the class "
					+ failure.getClass().getName() + ".");
			return WorkflowError.CHANGE_FAILED.response();
		}
	}

	@DeleteMapping(PATH + "/{key}")
	@Operation(summary = "Delete a workflow template",
			description = "Deletes 1 workflow template. The OpenCelium user needs the access level delete on it. The"
					+ " workflows stay as they are. The request has no header If-Match. The owner can use the name again"
					+ " after the delete." + ApiDocs.DELETED_SENDER)
	@ApiResponse(responseCode = "204", description = "The workflow template is deleted.")
	@ApiResponse(responseCode = "403", description = "access-denied: the OpenCelium user has an access level below"
			+ " delete on the workflow template." + ApiDocs.INACTIVE_SENDER)
	@ApiResponse(responseCode = "404", description = "workflow-template-not-found: no workflow template has the key, or"
			+ " the OpenCelium user has no access to it.")
	ResponseEntity<?> delete(@AuthenticationPrincipal UserPrincipal principal,
			@Parameter(description = "The template key.") @PathVariable String key) {
		return templates.delete(principal, key) ? ResponseEntity.noContent().build()
				: WorkflowError.TEMPLATE_NOT_FOUND.response();
	}

	@PostMapping(PATH + "/delete")
	@Operation(summary = "Delete a list of workflow templates",
			description = "Deletes each workflow template of the list, or none: an unknown template key, one without access"
					+ " or one with an access level below delete deletes nothing. The status code 404 comes before 403. The"
					+ " workflows stay as they are. The request has no header If-Match. A workflow template that another"
					+ " request deletes at the same time is not an error." + ApiDocs.DELETED_SENDER,
			requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
					description = "The workflow templates to delete, at most " + MAX_DELETE_BYTES + " bytes.",
					content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
							schema = @Schema(implementation = TemplateDeleteForm.class))))
	@ApiResponse(responseCode = "204", description = "Each workflow template of the list is deleted. A workflow"
			+ " template whose access level drops below delete during the request stays as it is, and core deletes the"
			+ " others.")
	@ApiResponse(responseCode = "400", description = "invalid-delete-request: the body is not {\"keys\": [...]} with 1"
			+ " to " + WorkflowBody.MAX_TEMPLATE_DELETE_KEYS + " template keys. invalid-workflow-body: the body is not exactly 1"
			+ " JSON object, or " + WorkflowError.READER_REFUSAL_TEXT)
	@ApiResponse(responseCode = "403", description = "access-denied: the OpenCelium user has an access level below"
			+ " delete on a workflow template of the list. The field keys names these template keys."
			+ ApiDocs.INACTIVE_SENDER)
	@ApiResponse(responseCode = "404", description = "workflow-template-not-found: no workflow template has a key of the"
			+ " list, or the OpenCelium user has no access to it. The field keys names these template keys.")
	@ApiResponse(responseCode = "413", description = "body-too-large: the body is larger than " + MAX_DELETE_BYTES
			+ " bytes.")
	@ApiResponse(responseCode = "415", description = "unsupported-media-type: the media type is not"
			+ " application/json.")
	ResponseEntity<?> deleteList(@AuthenticationPrincipal UserPrincipal principal,
			@Parameter(hidden = true)
			@RequestHeader(name = HttpHeaders.CONTENT_TYPE, required = false) @Nullable String contentType,
			@Parameter(hidden = true)
			@RequestHeader(name = HttpHeaders.CONTENT_LENGTH, required = false) @Nullable Long contentLength,
			@Parameter(hidden = true) InputStream body) throws IOException {
		return switch (BodyReader.readRequest(contentType, contentLength, body, MAX_DELETE_BYTES)) {
			case BodyResult.Refused refused -> refused.error().response();
			case BodyResult.Read read -> TemplateKeys.of(read.body())
				.<ResponseEntity<?>>map(request -> deleteAll(principal, request.keys()))
				.orElseGet(WorkflowError.INVALID_DELETE_REQUEST::response);
		};
	}

	private ResponseEntity<?> deleteAll(UserPrincipal principal, List<String> keys) {
		List<String> withoutAccess = templates.deleteMany(principal, keys);
		return withoutAccess.isEmpty() ? ResponseEntity.noContent().build()
				: WorkflowError.TEMPLATE_NOT_FOUND.responseWithKeys(withoutAccess);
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

	private static ResponseEntity<?> responseOf(TemplateChangeResult result) {
		return switch (result) {
			case TemplateChangeResult.Changed changed ->
				WorkflowTemplateResponse.of(HttpStatus.OK, changed.template());
			case TemplateChangeResult.Invalid invalid ->
				WorkflowError.INVALID_WORKFLOW_TEMPLATE.responseWith(invalid.check());
			case TemplateChangeResult.Refused refused -> refused.error().response();
		};
	}

	private static ResponseEntity<?> responseOf(TemplateUploadResult result) {
		return switch (result) {
			case TemplateUploadResult.UnknownFormat _ -> WorkflowError.UNKNOWN_TEMPLATE_FORMAT.response();
			case TemplateUploadResult.InvalidOldTemplate invalid ->
				WorkflowError.INVALID_OLD_TEMPLATE.responseWithIndex(invalid.index());
			case TemplateUploadResult.IncompleteOldTemplate incomplete ->
				WorkflowError.INCOMPLETE_OLD_TEMPLATE.responseWithStep(incomplete.index(), incomplete.step());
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

	@Schema(name = "OldTemplateProblem",
			description = "The more fields of the errors invalid-old-template and incomplete-old-template.")
	record OldTemplateProblem(
			@Schema(description = "Only in the errors invalid-old-template and incomplete-old-template: the index of the"
					+ " step, cut to 100 characters, or null without one.") @Nullable String index,
			@Schema(description = "Only in the error incomplete-old-template: the label of the method, or else its old"
					+ " name, cut to 100 characters.") @Nullable String step) {

	}

}
