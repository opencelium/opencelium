package io.opencelium.core.workflow.edit;

import java.io.IOException;
import java.io.InputStream;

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
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import io.opencelium.core.auth.InUserLine;
import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.config.ApiDocs;
import io.opencelium.core.config.ApiPath;
import io.opencelium.core.config.ApiProblem;
import io.opencelium.core.config.IfMatch;
import io.opencelium.core.workflow.shared.BodyReader;
import io.opencelium.core.workflow.shared.CheckResponse;
import io.opencelium.core.workflow.shared.ScriptsBusyException;
import io.opencelium.core.workflow.shared.WorkflowBody;
import io.opencelium.core.workflow.shared.WorkflowError;
import io.opencelium.core.workflow.shared.WorkflowForm;
import io.opencelium.core.workflow.shared.WorkflowResponse;

@RestController
@Tag(name = "Workflow changes", description = "The change of a workflow. It needs the access level edit on the workflow"
		+ " and the revision number that the HTTP client read.")
class WorkflowEditController {

	private static final String KEY_PATH = ApiPath.PREFIX + "/workflows/{key}";

	private static final String IF_MATCH_TEXT = "The revision number that the HTTP client read, as the strong entity tag of"
			+ " the header ETag of the read, for example \"3\". The value * is not permitted.";

	private static final String CHANGED_TEXT = "Core keeps the change: the read form of the changed workflow. The header"
			+ " ETag is the next revision number.";

	private static final String INVALID_WORKFLOW_TEXT = "invalid-workflow: the workflow has an error. The fields errors and"
			+ " warnings name each error and each warning, the same as the check of the workflow with its key.";

	private static final String READER_REFUSAL_TEXT = " an object in it has the same key 2 times, or it is above a limit of"
			+ " the JSON reader: 500 levels, a key of 50,000 bytes in UTF-8, a number of 1,000 characters.";

	private static final String DELETED_SENDER_TEXT = " An OpenCelium user who was deleted after its login, also the owner,"
			+ " gets the answer to a request without a valid token.";

	private static final String ACCESS_DENIED_TEXT = "access-denied: the OpenCelium user has an access level below edit on"
			+ " the workflow. Or the OpenCelium user is not the owner and its token has the role ADMIN, but the OpenCelium"
			+ " user is locked or does not have this role any more.";

	private static final String NOT_FOUND_TEXT = "workflow-not-found: no workflow has the key, or the OpenCelium user has no"
			+ " access to it.";

	private static final String NAME_IN_USE_TEXT = "workflow-name-in-use: the owner of the workflow has another workflow"
			+ " with the workflow name. The comparison is not case-sensitive. A change of only the case of the own name is"
			+ " permitted.";

	private static final String REVISION_MISMATCH_TEXT = "revision-mismatch: the header If-Match is not the revision number"
			+ " of the workflow. Another write changed the workflow, or the header is wrong. Or the workflow got a new owner"
			+ " during the change, which keeps the revision number. Read the workflow again.";

	private static final String TOO_LARGE_FOR_THE_DATABASE_TEXT = " or the workflow is too large for the database. The"
			+ " database needs more bytes than the JSON text for some values, for example for a long list of small numbers.";

	private static final String REVISION_REQUIRED_TEXT = "revision-required: the request has no header If-Match, or the"
			+ " header is *.";

	private static final String CHANGE_FAILED_TEXT = "change-failed: the change ended with an unexpected error. Read the"
			+ " workflow again to see whether core kept the change.";

	private static final String BUSY_TEXT = "scripts-busy: core examines the code of only a few scripts at the same"
			+ " time. The new and changed scripts of the workflow waited longer than 5 seconds together. Core keeps no"
			+ " change. Try again later. " + WorkflowError.BUSY_TEXT;

	private static final Log log = LogFactory.getLog(WorkflowEditController.class);

	private final WorkflowChangeService changes;

	WorkflowEditController(WorkflowChangeService changes) {
		this.changes = changes;
	}

	@InUserLine
	@PutMapping(KEY_PATH)
	@Operation(summary = "Change a workflow",
			description = "Replaces the name, the description, the settings and the draft of a workflow with those of the"
					+ " body, which has the form of a make. A description, a setting or a layout that the body does not have"
					+ " is removed. The workflow keeps its key, its owner and its ACL entries. The OpenCelium user needs the"
					+ " access level edit on the workflow. A new or changed setting above an admin limit is an error, and a"
					+ " setting without a change gives only a warning. Core compares each node with the stored node of its"
					+ " alias. A node"
					+ " has a change when a field other than its name differs. The OpenCelium user needs the access level"
					+ " execute on the connector and on the global variables of each new node and of each changed node, and"
					+ " the workflow limit of each of these global variables must have the workflow. A placeholder in an"
					+ " expression of such a node names a public item of its connector. For a node without a change, a"
					+ " missing access level, a workflow limit without the workflow or another placeholder gives only a"
					+ " warning. A syntax error in the code of a script is an error of a new or changed node, and core does"
					+ " not run the code. In an installation without a script service, as in the cloud mode, a script in"
					+ " such a node is an error. The code in a node without a change gets no check. But an"
					+ " OpenCelium user who is not the owner and who changes the order, or adds, changes or removes a node,"
					+ " needs the access level execute on the connector and on the global variables of each node, also of a"
					+ " node without a change. The response is the read form of the changed workflow, with the next revision"
					+ " number in the header ETag. Core keeps the full change or nothing." + DELETED_SENDER_TEXT,
			requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
					description = "The full workflow after the change, at most " + WorkflowBody.MAX_BYTES + " bytes.",
					content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
							schema = @Schema(implementation = WorkflowForm.class))))
	@Parameter(name = HttpHeaders.IF_MATCH, in = ParameterIn.HEADER, required = true,
			schema = @Schema(type = "string"), description = IF_MATCH_TEXT)
	@ApiResponse(responseCode = "200", description = CHANGED_TEXT,
			content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
					schema = @Schema(implementation = WorkflowResponse.class)))
	@ApiResponse(responseCode = "400", description = INVALID_WORKFLOW_TEXT + " invalid-workflow-body: the body is not"
			+ " exactly 1 JSON object, or" + READER_REFUSAL_TEXT,
			content = @Content(mediaType = ApiDocs.PROBLEM_JSON,
					schema = @Schema(allOf = { ApiProblem.class, CheckResponse.class })))
	@ApiResponse(responseCode = "403", description = ACCESS_DENIED_TEXT)
	@ApiResponse(responseCode = "404", description = NOT_FOUND_TEXT)
	@ApiResponse(responseCode = "409", description = NAME_IN_USE_TEXT)
	@ApiResponse(responseCode = "412", description = REVISION_MISMATCH_TEXT)
	@ApiResponse(responseCode = "413", description = "body-too-large: the body is larger than " + WorkflowBody.MAX_BYTES
			+ " bytes," + TOO_LARGE_FOR_THE_DATABASE_TEXT)
	@ApiResponse(responseCode = "415", description = "unsupported-media-type: the media type is not"
			+ " application/json.")
	@ApiResponse(responseCode = "428", description = REVISION_REQUIRED_TEXT)
	@ApiResponse(responseCode = "500", description = CHANGE_FAILED_TEXT)
	@ApiResponse(responseCode = "503", description = BUSY_TEXT)
	ResponseEntity<?> change(@AuthenticationPrincipal UserPrincipal principal,
			@Parameter(description = "The workflow key.") @PathVariable String key,
			@Parameter(hidden = true) @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) String ifMatch,
			@Parameter(hidden = true) @RequestHeader(name = HttpHeaders.CONTENT_TYPE, required = false) String contentType,
			@Parameter(hidden = true) @RequestHeader(name = HttpHeaders.CONTENT_LENGTH, required = false) Long contentLength,
			@Parameter(hidden = true) InputStream body) throws IOException {
		return answer(() -> changes.change(principal, key, IfMatch.of(ifMatch), contentType, contentLength, body));
	}

	@InUserLine
	@PatchMapping(KEY_PATH)
	@Operation(summary = "Change some parts of a workflow",
			description = "Changes only the parts of the paths of a JSON Patch (RFC 6902). A path is a JSON Pointer (RFC"
					+ " 6901) that starts with /name, /description, /settings or /draft, for example"
					+ " /draft/nodes/createCI_1/request/body. The operations use the read form of the workflow, so a"
					+ " workflow without a description has the description null, and a workflow without a choice has the"
					+ " empty object settings. Core applies the operations in their order, each on the result of the one"
					+ " before it. Then it examines the full workflow with the same rules as"
					+ " a change of the full workflow. The OpenCelium user needs the access level edit on the workflow. The"
					+ " response is the read form of the changed workflow, with the next revision number in the header"
					+ " ETag. Core keeps the change of all operations or nothing." + DELETED_SENDER_TEXT,
			requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
					description = "The JSON Patch: a list of at most " + JsonPatch.MAX_OPERATIONS + " operations, at most "
							+ WorkflowBody.MAX_BYTES + " bytes.",
					content = @Content(mediaType = BodyReader.JSON_PATCH,
							array = @ArraySchema(maxItems = JsonPatch.MAX_OPERATIONS,
									schema = @Schema(implementation = OperationForm.class)))))
	@Parameter(name = HttpHeaders.IF_MATCH, in = ParameterIn.HEADER, required = true,
			schema = @Schema(type = "string"), description = IF_MATCH_TEXT)
	@ApiResponse(responseCode = "200", description = CHANGED_TEXT,
			content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
					schema = @Schema(implementation = WorkflowResponse.class)))
	@ApiResponse(responseCode = "400", description = INVALID_WORKFLOW_TEXT + " invalid-patch: the JSON Patch has more than "
			+ JsonPatch.MAX_OPERATIONS + " operations, or an operation is incorrect for each workflow. The operation is not"
			+ " add, remove, replace, move or test, a necessary field is missing, a move puts a part into itself, or a path"
			+ " is not permitted. The field operation gives the index of the operation. invalid-patch-body: the body is not"
			+ " exactly 1 JSON array, or" + READER_REFUSAL_TEXT,
			content = @Content(mediaType = ApiDocs.PROBLEM_JSON,
					schema = @Schema(allOf = { ApiProblem.class, CheckResponse.class, OperationProblem.class })))
	@ApiResponse(responseCode = "403", description = ACCESS_DENIED_TEXT)
	@ApiResponse(responseCode = "404", description = NOT_FOUND_TEXT)
	@ApiResponse(responseCode = "409", description = "patch-failed: an operation does not agree with the workflow, for"
			+ " example a remove of a part that the workflow does not have, or a test with another value. The field"
			+ " operation gives the index of the operation. " + NAME_IN_USE_TEXT,
			content = @Content(mediaType = ApiDocs.PROBLEM_JSON,
					schema = @Schema(allOf = { ApiProblem.class, OperationProblem.class })))
	@ApiResponse(responseCode = "412", description = REVISION_MISMATCH_TEXT)
	@ApiResponse(responseCode = "413", description = "body-too-large: the body or the JSON text of the changed workflow is"
			+ " larger than " + WorkflowBody.MAX_BYTES + " bytes," + TOO_LARGE_FOR_THE_DATABASE_TEXT)
	@ApiResponse(responseCode = "415", description = "unsupported-media-type: the media type is not "
			+ BodyReader.JSON_PATCH + ". The media type application/json is not permitted either.")
	@ApiResponse(responseCode = "428", description = REVISION_REQUIRED_TEXT)
	@ApiResponse(responseCode = "500", description = CHANGE_FAILED_TEXT)
	@ApiResponse(responseCode = "503", description = BUSY_TEXT)
	ResponseEntity<?> patch(@AuthenticationPrincipal UserPrincipal principal,
			@Parameter(description = "The workflow key.") @PathVariable String key,
			@Parameter(hidden = true) @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) String ifMatch,
			@Parameter(hidden = true) @RequestHeader(name = HttpHeaders.CONTENT_TYPE, required = false) String contentType,
			@Parameter(hidden = true) @RequestHeader(name = HttpHeaders.CONTENT_LENGTH, required = false) Long contentLength,
			@Parameter(hidden = true) InputStream body) throws IOException {
		return answer(() -> changes.patch(principal, key, IfMatch.of(ifMatch), contentType, contentLength, body));
	}

	private static ResponseEntity<?> answer(ChangeCall change) throws IOException {
		try {
			return responseOf(change.run());
		}
		catch (AuthenticationException | AccessDeniedException refused) {
			throw refused;
		}
		catch (ScriptsBusyException _) {
			return WorkflowError.SCRIPTS_BUSY.response();
		}
		catch (RuntimeException failure) {
			// Only the class of an exception goes to the log: its text can hold a value of the workflow.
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
			case ChangeResult.OperationRefused refused ->
				refused.error().responseWithOperation(refused.operation());
		};
	}

	@FunctionalInterface
	private interface ChangeCall {

		ChangeResult run() throws IOException;

	}

	/**
	 * Only for the OpenAPI document: the endpoint reads each operation as a map, so that it can name an incorrect one
	 * and tell a {@code null} from a missing value.
	 */
	@Schema(name = "WorkflowPatchOperation", description = "1 operation of a JSON Patch (RFC 6902). Core ignores each other"
			+ " field.")
	record OperationForm(
			@Schema(description = "The operation. The operation copy is not permitted.",
					requiredMode = Schema.RequiredMode.REQUIRED,
					allowableValues = { "add", "remove", "replace", "move", "test" }) String op,
			@Schema(description = "The JSON Pointer (RFC 6901) of the part. Its first step is name, description, settings or"
					+ " draft, and each step has 50,000 bytes in UTF-8 or less. In an add and in a move, the step - is the"
					+ " place after the last element of a list. Each other operation needs a part that the workflow has.",
					requiredMode = Schema.RequiredMode.REQUIRED) String path,
			@Schema(description = "Necessary for a move: the JSON Pointer of the part that moves, with the rules of"
					+ " path. The path is not in this part.") String from,
			@Schema(description = "Necessary for an add, a replace and a test: any JSON value, also null. A test compares"
					+ " numbers by their value, so 1 and 1.0 are equal.") Object value) {

	}

	@Schema(name = "WorkflowPatchProblem", description = "The more field of the errors invalid-patch and patch-failed.")
	record OperationProblem(@Schema(description = "Only in the errors invalid-patch and patch-failed: the index of the"
			+ " first operation with the error, from 0. For a JSON Patch with too many operations, the index of the first"
			+ " one above the limit.") Integer operation) {

	}

}
