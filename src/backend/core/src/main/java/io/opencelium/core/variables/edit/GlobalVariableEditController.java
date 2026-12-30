package io.opencelium.core.variables.edit;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;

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
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.config.ApiDocs;
import io.opencelium.core.config.ApiPath;
import io.opencelium.core.config.ApiProblem;
import io.opencelium.core.config.IfMatch;
import io.opencelium.core.variables.shared.AddressRules;
import io.opencelium.core.variables.shared.BodyReader;
import io.opencelium.core.variables.shared.FieldRules;
import io.opencelium.core.variables.shared.GlobalVariableError;
import io.opencelium.core.variables.shared.GlobalVariableErrors;
import io.opencelium.core.variables.shared.GlobalVariableInUse;
import io.opencelium.core.variables.shared.GlobalVariableResponse;
import io.opencelium.core.variables.shared.GlobalVariableView;
import io.opencelium.core.variables.shared.WorkflowLimitRules;
import io.opencelium.core.variables.store.DeleteResult;
import io.opencelium.core.variables.store.GlobalVariableService;
import io.opencelium.core.variables.use.GlobalVariableUses;
import io.opencelium.core.variables.use.UsingConnectors;

@RestController
@Tag(name = "Global variable changes", description = "The change and the delete of a global variable. A change needs"
		+ " the access level edit on the global variable and the revision number that the HTTP client read. A delete"
		+ " needs the access level delete.")
class GlobalVariableEditController {

	private static final String KEY_PATH = ApiPath.PREFIX + "/global-variables/{key}";

	private static final String IN_USE_TEXT = "The workflows and the connectors of each owner count. The field workflows"
			+ " gives the workflow key and the name of each workflow that stops the request and that the OpenCelium user"
			+ " can read, and the field connectors gives the connector key and the name of each such connector. The field"
			+ " hidden gives the number of the others.";

	private static final Log log = LogFactory.getLog(GlobalVariableEditController.class);

	private final GlobalVariableService variables;

	private final GlobalVariableChangeService changes;

	GlobalVariableEditController(GlobalVariableService variables, GlobalVariableChangeService changes) {
		this.variables = variables;
		this.changes = changes;
	}

	@PatchMapping(KEY_PATH)
	@Operation(summary = "Change a global variable",
			description = "Changes 1 field or more of a global variable. A field that the body does not have stays as it"
					+ " is. A value of null is the new value, a description of null removes the description, and workflows"
					+ " as null removes the workflow limit. A secret global variable keeps its secret when the body has no"
					+ " value, but a new address and a change of secret must also give the value, also from the owner."
					+ " With secret as false, the global variable has no addresses any more. While a workflow or a"
					+ " connector has a reference to the global variable, core refuses a new name and a change of"
					+ " secret. It also refuses a new workflow limit without a workflow that has a reference, and each"
					+ " new workflow limit while a connector has one. A change needs the access level edit on the global"
					+ " variable: as the owner, through an ACL entry of edit or higher, or through the permission rule"
					+ " tenant admin. The response is the read form of the changed global variable, with "
					+ FieldRules.SECRET_MASK + " as the value of a secret one, and with the next revision number in the"
					+ " header ETag. After a change with a value, it also has the field waiting: the connectors that"
					+ " send no request to a new address until their owner accepts it. With acceptAddresses true, core"
					+ " accepts the new address in the connectors of the OpenCelium user who sends the change. A"
					+ " request that breaks a rule keeps nothing." + ApiDocs.DELETED_SENDER,
			requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
					description = "The fields that change, 1 or more, at most " + BodyReader.MAX_BYTES + " bytes.",
					content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
							schema = @Schema(implementation = ChangeForm.class))))
	@Parameter(name = HttpHeaders.IF_MATCH, in = ParameterIn.HEADER, required = true,
			schema = @Schema(type = "string"), description = "The revision number that the HTTP client read, as the"
					+ " strong entity tag of the header ETag of the read, for example \"3\". The value * is not"
					+ " permitted.")
	@ApiResponse(responseCode = "200", description = "Core keeps the change: the read form of the changed global"
			+ " variable, and after a change with a value also the connectors that wait. The header ETag is the next"
			+ " revision number.",
			content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
					schema = @Schema(implementation = ChangedGlobalVariableResponse.class)))
	@ApiResponse(responseCode = "400", description = "invalid-global-variable: a field of the body breaks a rule. The"
			+ " field errors names each such field with a problem code: unknown-field, missing-field, wrong-type,"
			+ " outside-limits, control-character, wrong-form, mask-value or not-permitted."
			+ " invalid-global-variable-body: the body is not exactly 1 JSON object, or it has no field, or an object in"
			+ " it has the same key 2 times, or it is above a limit of the JSON reader, for example "
			+ BodyReader.MAX_PARSER_LEVELS + " levels.",
			content = @Content(mediaType = ApiDocs.PROBLEM_JSON,
					schema = @Schema(allOf = { ApiProblem.class, GlobalVariableErrors.class })))
	@ApiResponse(responseCode = "403", description = "access-denied: the OpenCelium user has an access level below edit"
			+ " on the global variable." + ApiDocs.INACTIVE_SENDER + " When the lock comes while core accepts the new"
			+ " address in the connectors, core keeps the new value and the addresses that it accepted before.")
	@ApiResponse(responseCode = "404", description = "global-variable-not-found: no global variable has the key, or the"
			+ " OpenCelium user has no access level on it. workflow-not-found: a new workflow key of the field workflows is"
			+ " not the key of a workflow, or the OpenCelium user has no access to the workflow. The response does not name"
			+ " the key. A workflow key that the workflow limit has already needs no access.")
	@ApiResponse(responseCode = "409", description = "global-variable-in-use: a workflow or a connector has a reference"
			+ " to the global variable, and the change gives a new name, also only with other capital letters, or it"
			+ " changes secret, or it gives a new workflow limit. A new workflow limit with each workflow that has a"
			+ " reference is permitted while no connector has one. " + IN_USE_TEXT
			+ " global-variable-name-in-use: another global variable of the tenant has the new name, also one that the"
			+ " OpenCelium user has no access to. The comparison is not case-sensitive. The response names no owner. A"
			+ " change of only the case of the own name is permitted while no workflow and no connector uses the"
			+ " global variable.",
			content = @Content(mediaType = ApiDocs.PROBLEM_JSON,
					schema = @Schema(allOf = { ApiProblem.class, GlobalVariableInUse.class })))
	@ApiResponse(responseCode = "412", description = "revision-mismatch: the header If-Match is not the revision number"
			+ " of the global variable. Another write changed the global variable, or the header is wrong. Read the"
			+ " global variable again.")
	@ApiResponse(responseCode = "413", description = "body-too-large: the body is larger than " + BodyReader.MAX_BYTES
			+ " bytes.")
	@ApiResponse(responseCode = "415", description = "unsupported-media-type: the body does not have the media type"
			+ " application/json.")
	@ApiResponse(responseCode = "428", description = "revision-required: the request has no header If-Match, or the"
			+ " header is *.")
	@ApiResponse(responseCode = "500", description = "change-failed: the change ended with an unexpected error. Read the"
			+ " global variable again to see whether core kept the change. Core can have kept the new value and"
			+ " accepted its address in only some of the connectors. Each other connector waits.")
	ResponseEntity<?> change(@AuthenticationPrincipal UserPrincipal principal,
			@Parameter(description = "The global variable key.") @PathVariable String key,
			@Parameter(hidden = true) @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) String ifMatch,
			@Parameter(hidden = true)
			@RequestHeader(name = HttpHeaders.CONTENT_TYPE, required = false) String mediaType,
			@Parameter(hidden = true) InputStream body) throws IOException {
		try {
			return responseOf(changes.change(principal, key, IfMatch.of(ifMatch), mediaType, body));
		}
		catch (AuthenticationException | AccessDeniedException refused) {
			throw refused;
		}
		catch (RuntimeException failure) {
			// Only the class: the text of the exception can hold a value of the body.
			log.error("The change of a global variable failed with an exception of the class "
					+ failure.getClass().getName() + ".");
			return GlobalVariableError.CHANGE_FAILED.response();
		}
	}

	@DeleteMapping(KEY_PATH)
	@Operation(summary = "Delete a global variable",
			description = "Deletes 1 global variable that no workflow and no connector uses. It needs the access level"
					+ " delete on it: as the owner, through an ACL entry of delete or admin, or through the permission"
					+ " rule tenant admin. The request has no header If-Match. After the delete, a new global variable"
					+ " can have the name." + ApiDocs.DELETED_SENDER)
	@ApiResponse(responseCode = "204", description = "The global variable is deleted.")
	@ApiResponse(responseCode = "403", description = "access-denied: the OpenCelium user has an access level below"
			+ " delete on the global variable." + ApiDocs.INACTIVE_SENDER)
	@ApiResponse(responseCode = "404", description = "global-variable-not-found: no global variable has the key, or the"
			+ " OpenCelium user has no access level on it.")
	@ApiResponse(responseCode = "409", description = "global-variable-in-use: a workflow or a connector has a reference"
			+ " to the global variable, so core does not delete it. " + IN_USE_TEXT,
			content = @Content(mediaType = ApiDocs.PROBLEM_JSON,
					schema = @Schema(allOf = { ApiProblem.class, GlobalVariableInUse.class })))
	ResponseEntity<?> delete(@AuthenticationPrincipal UserPrincipal principal,
			@Parameter(description = "The global variable key.") @PathVariable String key) {
		return switch (variables.delete(principal, key)) {
			case DeleteResult.Deleted _ -> ResponseEntity.noContent().build();
			case DeleteResult.NotFound _ -> GlobalVariableError.NOT_FOUND.response();
			case DeleteResult.InUse inUse -> inUse(inUse.uses());
		};
	}

	private static ResponseEntity<?> responseOf(ChangeResult result) {
		return switch (result) {
			case ChangeResult.Changed changed -> changed(changed.variable(), changed.waiting());
			case ChangeResult.Invalid invalid ->
				GlobalVariableError.INVALID_FIELDS.responseWithErrors(invalid.errors());
			case ChangeResult.InUse inUse -> inUse(inUse.uses());
			case ChangeResult.Refused refused -> refused.error().response();
		};
	}

	private static ResponseEntity<ChangedGlobalVariableResponse> changed(GlobalVariableView variable,
			@Nullable UsingConnectors waiting) {
		ResponseEntity<GlobalVariableResponse> read = GlobalVariableResponse.of(HttpStatus.OK, variable);
		return ResponseEntity.status(read.getStatusCode())
			.headers(read.getHeaders())
			.body(new ChangedGlobalVariableResponse(read.getBody(), waiting == null ? null
					: new ChangedGlobalVariableResponse.Waiting(entriesOf(waiting), waiting.hidden())));
	}

	private static List<GlobalVariableInUse.Entry> entriesOf(UsingConnectors connectors) {
		return connectors.readable()
			.stream()
			.map(connector -> new GlobalVariableInUse.Entry(connector.key(), connector.name()))
			.toList();
	}

	private static ResponseEntity<ProblemDetail> inUse(GlobalVariableUses uses) {
		List<GlobalVariableInUse.Entry> workflows = uses.workflows()
			.readable()
			.stream()
			.map(workflow -> new GlobalVariableInUse.Entry(workflow.key(), workflow.name()))
			.toList();
		return GlobalVariableError.IN_USE
			.responseWithUses(new GlobalVariableInUse(workflows, entriesOf(uses.connectors()), uses.hidden()));
	}

	/**
	 * Only for the OpenAPI document: the endpoint reads the body as a map, so that it can tell a field with
	 * {@code null} from a field that the body does not have.
	 */
	@Schema(name = "GlobalVariableChange", description = "The fields of a global variable that change, 1 or more. A"
			+ " field that is not in the body stays as it is. The body has no other field.")
	record ChangeForm(@Schema(description = "The new name, with the rules of the make: 1 to "
			+ FieldRules.NAME_MAX_LENGTH + " characters, first an ASCII letter, and then only ASCII letters, digits, _"
			+ " and -. It cannot be null. It is unique in the tenant, and the comparison is not case-sensitive.")
			String name,
			@Schema(description = "The new value, any JSON value, with the rules of the make: "
					+ FieldRules.VALUE_MAX_LEVELS + " levels or less, and only numbers of "
					+ FieldRules.VALUE_MAX_DIGITS + " digits or less that the database keeps as they are. Null is the"
					+ " new value null. The new value of a secret global variable is a text of 1 character or more. "
					+ FieldRules.SECRET_MASK + " is not permitted while the global variable is secret, also with a"
					+ " change to false. The value is necessary with a new address, with a change of"
					+ " secret and with acceptAddresses true.") Object value,
			@Schema(description = "The new description: a text of " + FieldRules.DESCRIPTION_MAX_LENGTH
					+ " characters or less without half of a surrogate pair, or null to remove it.")
			String description,
			@ArraySchema(minItems = 1, maxItems = WorkflowLimitRules.MAX_WORKFLOWS,
					arraySchema = @Schema(description = "The new workflow limit: the keys of the only workflows that can"
							+ " use the global variable after the change; no connector can use it. The OpenCelium user"
							+ " must have access to each workflow that the change adds. Null removes the workflow"
							+ " limit, and each workflow can then use the global variable."))
			List<String> workflows,
			@Schema(description = "True for a secret global variable; false or null for one that is not secret. A"
					+ " change to true makes the value and the addresses necessary, and a change to false or null makes"
					+ " the value necessary.") Boolean secret,
			@ArraySchema(minItems = 1, maxItems = AddressRules.MAX_ADDRESSES,
					arraySchema = @Schema(description = "Each address that a request can send the secret to after the"
							+ " change, with the rules of the make. A list without a stored address removes that address."
							+ " Null is not permitted for a secret global variable, and only null is permitted for"
							+ " another one."))
			List<String> addresses,
			@Schema(description = "True accepts the new address of the value in each connector of the OpenCelium user"
					+ " who sends the change, but only for a request whose old address is an accepted address. Core does"
					+ " not accept the address of a request whose URL or fixed host text changed in the invoker or in"
					+ " the connector after the last acceptance, of a host or port with a text of another global"
					+ " variable, or of a host that gets a text next to the value only with the new value. Such a"
					+ " connector is in the field waiting. Thus it accepts less than the same field of a connector,"
					+ " which accepts the address of each request. A connector of another owner waits, and also a"
					+ " connector whose new address breaks a rule for a secret global variable. True needs the field"
					+ " value and is not permitted for a secret global variable. False, null and no field accept no"
					+ " address.", defaultValue = "false")
			Boolean acceptAddresses) {

	}

}
