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
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.authz.ResourceAccessDeniedException;
import io.opencelium.core.config.ApiDocs;
import io.opencelium.core.config.ApiPath;
import io.opencelium.core.config.ApiProblem;
import io.opencelium.core.config.IfMatch;
import io.opencelium.core.variables.shared.AddressRules;
import io.opencelium.core.variables.shared.BodyReader;
import io.opencelium.core.variables.shared.FieldRules;
import io.opencelium.core.variables.shared.GlobalVariableError;
import io.opencelium.core.variables.shared.GlobalVariableErrors;
import io.opencelium.core.variables.shared.GlobalVariableResponse;
import io.opencelium.core.variables.store.GlobalVariableService;

/**
 * The endpoints of the change and of the delete of a global variable. Each makes 1 call of a service, which holds the
 * rules, and changes the result into a response. A session JWT is sufficient. A change takes the header
 * {@code If-Match} with the revision number that the HTTP client read, and a delete takes no such header.
 * <p>
 * An OpenCelium user without an access level on the global variable gets the same response as for a key that no global
 * variable has. An access level that is too low is a refusal of the access control, which the endpoints hand on, so
 * that the access-denied handler of the security chain answers it with the status code 403.
 * <p>
 * An unexpected error of the change gets the error {@code change-failed}. The log line and the response name no value of
 * the body, because the text of an exception can hold one: the log line holds only the class of the exception. A
 * connection that fails during the read of the body is no error of the change, so the servlet container handles it.
 */
@RestController
@Tag(name = "Global variable changes", description = "The change and the delete of a global variable. A change needs"
		+ " the access level edit on the global variable and the revision number that the HTTP client read. A delete"
		+ " needs the access level delete.")
class GlobalVariableEditController {

	private static final String KEY_PATH = ApiPath.PREFIX + "/global-variables/{key}";

	private static final Log log = LogFactory.getLog(GlobalVariableEditController.class);

	private final GlobalVariableService variables;

	private final GlobalVariableChangeService changes;

	GlobalVariableEditController(GlobalVariableService variables, GlobalVariableChangeService changes) {
		this.variables = variables;
		this.changes = changes;
	}

	/**
	 * The status codes come in this order: 404 and 403 of the access, 428 and 412 of the revision number, 415, 413 and
	 * 400 of the body, and then 409 of the name.
	 *
	 * @param ifMatch   the header {@code If-Match}; {@code null} for a request without it
	 * @param mediaType the media type of the body; {@code null} for a request without it
	 * @param body      the body of the request, which the service reads only after the access and the revision number
	 * @throws IOException when the connection to the HTTP client fails during the read of the body
	 */
	@PatchMapping(KEY_PATH)
	@Operation(summary = "Change a global variable",
			description = "Changes 1 field or more of a global variable. A field that the body does not have stays as it"
					+ " is. A value of null is the new value, and a description of null removes the description. A secret"
					+ " global variable keeps its secret when the body has no value, but a new address and a change of"
					+ " secret must also give the value, also from the owner. With secret as false, the global variable"
					+ " has no addresses any more. A change needs the access level edit on the global variable: as the"
					+ " owner, through an ACL entry of edit or higher, or through the permission rule tenant admin. The"
					+ " response is the read form of the changed global variable, with " + FieldRules.SECRET_MASK
					+ " as the value of a secret one, and with the next revision number in the header ETag. A request"
					+ " that breaks a rule keeps nothing.",
			requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
					description = "The fields that change, 1 or more, at most " + BodyReader.MAX_BYTES + " bytes.",
					content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
							schema = @Schema(implementation = ChangeForm.class))))
	@Parameter(name = HttpHeaders.IF_MATCH, in = ParameterIn.HEADER, required = true,
			schema = @Schema(type = "string"), description = "The revision number that the HTTP client read, as the"
					+ " strong entity tag of the header ETag of the read, for example \"3\". The value * is not"
					+ " permitted.")
	@ApiResponse(responseCode = "200", description = "Core keeps the change: the read form of the changed global"
			+ " variable. The header ETag is the next revision number.",
			content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
					schema = @Schema(implementation = GlobalVariableResponse.class)))
	@ApiResponse(responseCode = "400", description = "invalid-global-variable: a field of the body breaks a rule. The"
			+ " field errors names each such field with a problem code: unknown-field, missing-field, wrong-type,"
			+ " outside-limits, control-character, wrong-form, mask-value or not-permitted."
			+ " invalid-global-variable-body: the body is not exactly 1 JSON object, or it has no field, or an object in"
			+ " it has the same key 2 times, or it is above a limit of the JSON reader, for example "
			+ BodyReader.MAX_PARSER_LEVELS + " levels.",
			content = @Content(mediaType = ApiDocs.PROBLEM_JSON,
					schema = @Schema(allOf = { ApiProblem.class, GlobalVariableErrors.class })))
	@ApiResponse(responseCode = "403", description = "access-denied: the OpenCelium user has an access level below edit"
			+ " on the global variable.")
	@ApiResponse(responseCode = "404", description = "global-variable-not-found: no global variable has the key, or the"
			+ " OpenCelium user has no access level on it.")
	@ApiResponse(responseCode = "409", description = "global-variable-name-in-use: another global variable of the tenant"
			+ " has the new name, also one that the OpenCelium user has no access to. The comparison is not"
			+ " case-sensitive. The response names no owner. A change of only the case of the own name is permitted.")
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
			+ " global variable again to see whether core kept the change.")
	ResponseEntity<?> change(@AuthenticationPrincipal UserPrincipal principal,
			@Parameter(description = "The global variable key.") @PathVariable String key,
			@Parameter(hidden = true) @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) String ifMatch,
			@Parameter(hidden = true)
			@RequestHeader(name = HttpHeaders.CONTENT_TYPE, required = false) String mediaType,
			@Parameter(hidden = true) InputStream body) throws IOException {
		try {
			return responseOf(changes.change(principal, key, IfMatch.of(ifMatch), mediaType, body));
		}
		catch (ResourceAccessDeniedException refusal) {
			throw refusal;
		}
		catch (RuntimeException failure) {
			log.error("The change of a global variable failed with an exception of the class "
					+ failure.getClass().getName() + ".");
			return GlobalVariableError.CHANGE_FAILED.response();
		}
	}

	@DeleteMapping(KEY_PATH)
	@Operation(summary = "Delete a global variable",
			description = "Deletes 1 global variable. It needs the access level delete on the global variable: as the"
					+ " owner, through an ACL entry of delete or admin, or through the permission rule tenant admin. The"
					+ " request has no header If-Match. After the delete, a new global variable can have the name.")
	@ApiResponse(responseCode = "204", description = "The global variable is deleted.")
	@ApiResponse(responseCode = "403", description = "access-denied: the OpenCelium user has an access level below"
			+ " delete on the global variable.")
	@ApiResponse(responseCode = "404", description = "global-variable-not-found: no global variable has the key, or the"
			+ " OpenCelium user has no access level on it.")
	ResponseEntity<?> delete(@AuthenticationPrincipal UserPrincipal principal,
			@Parameter(description = "The global variable key.") @PathVariable String key) {
		return variables.delete(principal, key) ? ResponseEntity.noContent().build()
				: GlobalVariableError.NOT_FOUND.response();
	}

	private static ResponseEntity<?> responseOf(ChangeResult result) {
		return switch (result) {
			case ChangeResult.Changed changed -> GlobalVariableResponse.of(HttpStatus.OK, changed.variable());
			case ChangeResult.Invalid invalid ->
				GlobalVariableError.INVALID_FIELDS.responseWithErrors(invalid.errors());
			case ChangeResult.Refused refused -> refused.error().response();
		};
	}

	/**
	 * The form of the body of a change in the OpenAPI document; the endpoint reads the body as a map, so that it can
	 * tell a field with {@code null} from a field that the body does not have.
	 *
	 * @param name        the new name
	 * @param value       the new value
	 * @param description the new description
	 * @param secret      {@code true} to make the global variable secret
	 * @param addresses   the new addresses of the secret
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
					+ " change to false. The value is necessary with a new address and with a change of"
					+ " secret.") Object value,
			@Schema(description = "The new description: a text of " + FieldRules.DESCRIPTION_MAX_LENGTH
					+ " characters or less without half of a surrogate pair, or null to remove it.")
			String description,
			@Schema(description = "True for a secret global variable; false or null for one that is not secret. A"
					+ " change to true makes the value and the addresses necessary, and a change to false or null makes"
					+ " the value necessary.") Boolean secret,
			@ArraySchema(minItems = 1, maxItems = AddressRules.MAX_ADDRESSES,
					arraySchema = @Schema(description = "Each address that a request can send the secret to after the"
							+ " change, with the rules of the make. A list without a stored address removes that address."
							+ " Null is not permitted for a secret global variable, and only null is permitted for"
							+ " another one."))
			List<String> addresses) {

	}

}
