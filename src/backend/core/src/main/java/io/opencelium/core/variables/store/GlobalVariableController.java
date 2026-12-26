package io.opencelium.core.variables.store;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Locale;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonRawValue;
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
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.authz.MemberOnly;
import io.opencelium.core.authz.TenantAdminOnly;
import io.opencelium.core.config.ApiDocs;
import io.opencelium.core.config.ApiPath;
import io.opencelium.core.config.ApiProblem;
import io.opencelium.core.variables.shared.AddressRules;
import io.opencelium.core.variables.shared.BodyReader;
import io.opencelium.core.variables.shared.BodyResult;
import io.opencelium.core.variables.shared.FieldRules;
import io.opencelium.core.variables.shared.GlobalVariableError;
import io.opencelium.core.variables.shared.GlobalVariableErrors;
import io.opencelium.core.variables.shared.GlobalVariableResponse;
import io.opencelium.core.variables.shared.WorkflowLimitRules;
import io.opencelium.execution.request.ProxyAddress;

/**
 * The endpoints of the make and of the read of a global variable, and of the list. Each makes 1 call of
 * {@link GlobalVariableService}, which holds the rules, and changes the result into a response. The make needs the
 * permission rule "member", and it refuses a sender that was deleted after its login as a request without a valid
 * token. For the read and the list, a session JWT is sufficient. The query parameter {@code all} of the list with the
 * only value {@code true} gives the tenant admin each global variable of the tenant, and another OpenCelium user gets
 * the status code 403.
 * <p>
 * An unexpected error of the make gets the error {@code make-failed}. The log line and the response name no value of
 * the body, because the text of an exception can hold one: the log line holds only the class of the exception. A
 * connection that fails during the read of the body is no error of the make, so the servlet container handles it.
 */
@RestController
@Tag(name = "Global variables", description = "The values with a name that the workflows of the tenant can use.")
class GlobalVariableController {

	static final String PATH = ApiPath.PREFIX + "/global-variables";

	/** The query parameter of the list of each global variable of the tenant, with its only value. */
	private static final String ALL_VARIABLES = "all=true";

	private static final Log log = LogFactory.getLog(GlobalVariableController.class);

	private final GlobalVariableService variables;

	GlobalVariableController(GlobalVariableService variables) {
		this.variables = variables;
	}

	/**
	 * @param mediaType the media type of the body; {@code null} for a request without it
	 * @param body      the body of the request, which {@link BodyReader} reads up to its size limit
	 * @throws IOException when the connection to the HTTP client fails during the read of the body
	 */
	@MemberOnly
	@PostMapping(PATH)
	@Operation(summary = "Make a global variable",
			description = "Makes a global variable with a name and a value. The OpenCelium user is its owner, and only"
					+ " the owner and the tenant admin have access to it. With secret as true, core keeps the value"
					+ " encrypted, and each response shows " + FieldRules.SECRET_MASK + " in its place. With the field"
					+ " workflows, only the workflows of its list can use the global variable. The response is the read"
					+ " form of the new global variable, with the revision number 1 in the header ETag. A request that"
					+ " breaks a rule keeps nothing. A sender that was deleted after its login gets the answer to a"
					+ " request without a valid token.",
			requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
					description = "The global variable, at most " + BodyReader.MAX_BYTES + " bytes.",
					content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
							schema = @Schema(implementation = MakeForm.class))))
	@ApiResponse(responseCode = "201", description = "The read form of the new global variable. The header ETag is its"
			+ " revision number \"1\".",
			content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
					schema = @Schema(implementation = GlobalVariableResponse.class)))
	@ApiResponse(responseCode = "400", description = "invalid-global-variable: a field of the body breaks a rule. The"
			+ " field errors names each such field with a problem code: unknown-field, missing-field, wrong-type,"
			+ " outside-limits, control-character, wrong-form, mask-value or not-permitted."
			+ " invalid-global-variable-body: the body is not exactly 1 JSON object, or an object in it has the same key"
			+ " 2 times, or it is above a limit of the JSON reader, for example " + BodyReader.MAX_PARSER_LEVELS
			+ " levels.",
			content = @Content(mediaType = ApiDocs.PROBLEM_JSON,
					schema = @Schema(allOf = { ApiProblem.class, GlobalVariableErrors.class })))
	@ApiResponse(responseCode = "404", description = "workflow-not-found: a workflow key of the field workflows is not"
			+ " the key of a workflow, or the OpenCelium user has no access to the workflow. The response does not name the"
			+ " key.")
	@ApiResponse(responseCode = "409", description = "global-variable-name-in-use: a global variable of the tenant has"
			+ " the name, also one that the OpenCelium user has no access to. The comparison is not case-sensitive. The"
			+ " response names no owner. too-many-global-variables: the OpenCelium user owns "
			+ GlobalVariableService.MAX_OF_AN_OWNER + " global variables or more. The global variables that others share"
			+ " with the user do not count.")
	@ApiResponse(responseCode = "413", description = "body-too-large: the body is larger than " + BodyReader.MAX_BYTES
			+ " bytes.")
	@ApiResponse(responseCode = "415", description = "unsupported-media-type: the body does not have the media type"
			+ " application/json.")
	@ApiResponse(responseCode = "500", description = "make-failed: the make ended with an unexpected error. Core can"
			+ " have kept the global variable, or not.")
	ResponseEntity<?> make(@AuthenticationPrincipal UserPrincipal principal,
			@Parameter(hidden = true)
			@RequestHeader(name = HttpHeaders.CONTENT_TYPE, required = false) String mediaType,
			@Parameter(hidden = true) InputStream body) throws IOException {
		try {
			return switch (BodyReader.readRequest(mediaType, body)) {
				case BodyResult.Refused refused -> refused.error().response();
				case BodyResult.Read read -> responseOf(variables.make(principal, read.body()));
			};
		}
		catch (RuntimeException failure) {
			log.error("The make of a global variable failed with an exception of the class "
					+ failure.getClass().getName() + ".");
			return GlobalVariableError.MAKE_FAILED.response();
		}
	}

	@GetMapping(PATH + "/{key}")
	@Operation(summary = "Read a global variable",
			description = "Gives the read form of the global variable to each OpenCelium user with the access level view or"
					+ " higher on it: as the owner, through an ACL entry, or through the permission rule tenant admin."
					+ " The value of a secret global variable is " + FieldRules.SECRET_MASK + " for each access level."
					+ " The header ETag is the revision number of the global variable, for example \"1\".")
	@ApiResponse(responseCode = "200", description = "The read form of the global variable. The header ETag is its"
			+ " revision number.",
			content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
					schema = @Schema(implementation = GlobalVariableResponse.class)))
	@ApiResponse(responseCode = "404", description = "global-variable-not-found: no global variable has the key, or the"
			+ " OpenCelium user has no access level on it.")
	ResponseEntity<?> read(@AuthenticationPrincipal UserPrincipal principal,
			@Parameter(description = "The global variable key.") @PathVariable String key) {
		return variables.read(principal, key)
			.<ResponseEntity<?>>map(found -> GlobalVariableResponse.of(HttpStatus.OK, found))
			.orElseGet(GlobalVariableError.NOT_FOUND::response);
	}

	@GetMapping(PATH)
	@Operation(summary = "List the global variables",
			description = "A JSON array without pages, in the order of the names, not case-sensitive: 1 entry for each"
					+ " global variable that the OpenCelium user owns, and for each global variable with an ACL entry for"
					+ " the user or for each OpenCelium user. The tenant admin gets only the global variables that it owns"
					+ " or that are shared with it, and the query parameter all=true gives it each global variable of the"
					+ " tenant. An entry has the fields of the read, but no field value when the JSON text of the value"
					+ " has more than " + GlobalVariableService.LISTED_VALUE_MAX_BYTES + " bytes.")
	@Parameter(name = "all", in = ParameterIn.QUERY, schema = @Schema(type = "string", allowableValues = "true"),
			description = "With the value true: the list of each global variable of the tenant, in the same form. Only"
					+ " for the permission rule tenant admin, and another OpenCelium user gets 403 with the error"
					+ " access-denied. The field access of each entry is then the access level of the tenant admin.")
	@ApiResponse(responseCode = "200", description = "The global variables; an empty array when the OpenCelium user has"
			+ " none.",
			content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
					array = @ArraySchema(schema = @Schema(implementation = ListItem.class))))
	@ApiResponse(responseCode = "403", description = "access-denied: the query parameter all=true, and the OpenCelium"
			+ " user does not pass the permission rule tenant admin.")
	@ApiResponse(responseCode = "503", description = "list-busy: core sends only 1 list at a time to each OpenCelium"
			+ " user, also with all=true. This list waited some seconds for the end of another one, or too many lists of the"
			+ " user wait already. The same request can succeed later.")
	List<ListItem> list(@AuthenticationPrincipal UserPrincipal principal) {
		return variables.list(principal).stream().map(ListItem::of).toList();
	}

	/**
	 * The list of each global variable of the current tenant, in the form of {@link #list}, for the tenant admin only:
	 * the method security refuses another OpenCelium user with the status code 403. Only the query parameter {@code all}
	 * with the value {@code true} selects this list; without it, the tenant admin gets {@link #list}.
	 */
	@TenantAdminOnly
	@GetMapping(path = PATH, params = ALL_VARIABLES)
	@Hidden
	List<ListItem> listAll(@AuthenticationPrincipal UserPrincipal principal) {
		return variables.listAll(principal).stream().map(ListItem::of).toList();
	}

	/** The response of a list that {@link OneListForEachUser} refused before the call of an endpoint. */
	@ExceptionHandler(ListBusyException.class)
	ResponseEntity<ProblemDetail> listBusy() {
		return GlobalVariableError.LIST_BUSY.response();
	}

	private static ResponseEntity<?> responseOf(MakeResult result) {
		return switch (result) {
			case MakeResult.Made made -> GlobalVariableResponse.of(HttpStatus.CREATED, made.variable());
			case MakeResult.Invalid invalid -> GlobalVariableError.INVALID_FIELDS.responseWithErrors(invalid.errors());
			case MakeResult.UnknownWorkflow _ -> GlobalVariableError.WORKFLOW_NOT_FOUND.response();
			case MakeResult.TooMany _ -> GlobalVariableError.TOO_MANY.response();
			case MakeResult.NameInUse _ -> GlobalVariableError.NAME_IN_USE.response();
		};
	}

	/**
	 * The JSON form of an entry of the list. Each field is in the entry, also a field with {@code null}, but not a value
	 * that is too large for a list.
	 *
	 * @param key         the global variable key
	 * @param name        the name
	 * @param value       the JSON text of the value, which goes into the entry as it is; {@code null} for an entry
	 *                    without the field
	 * @param description the description, or {@code null}
	 * @param workflows   the workflow keys of the workflow limit, or {@code null} when each workflow can use the global
	 *                    variable
	 * @param secret      {@code true} for a secret global variable
	 * @param addresses   the addresses of the secret, or {@code null} for a global variable that is not secret
	 * @param owner       the username of the owner, or {@code null} when the owner does not exist any more
	 * @param access      the access level of the OpenCelium user who lists, in lower case
	 */
	@JsonInclude(JsonInclude.Include.ALWAYS)
	@Schema(name = "GlobalVariableListItem", description = "A global variable of the list. Each field is in the entry,"
			+ " also a field with null, but not a value that is too large for the list.")
	record ListItem(@Schema(description = "The global variable key.") String key,
			@Schema(description = "The name.") String name,
			@JsonRawValue @JsonInclude(JsonInclude.Include.NON_NULL)
			@Schema(description = "The value, any JSON value, also null. The field is missing when the JSON text of the"
					+ " value has more than " + GlobalVariableService.LISTED_VALUE_MAX_BYTES + " bytes in UTF-8, without"
					+ " spaces between its parts. The read of the global variable gives each value. The value of a secret"
					+ " global variable is always " + FieldRules.SECRET_MASK + ".") Object value,
			@Schema(description = "The description, or null.") String description,
			@Schema(description = "The workflow limit: the keys of the only workflows that can use the global variable."
					+ " Null when each workflow can use it. The key of a deleted workflow stays in the list.")
			List<String> workflows,
			@Schema(description = "True for a secret global variable: core keeps its value encrypted, and no response"
					+ " shows it.") boolean secret,
			@Schema(description = "The addresses that a request can send the secret to, each 1 time as"
					+ " scheme://host:port. Null for a global variable that is not secret.") List<String> addresses,
			@Schema(description = "The username of the owner, or null when the owner does not exist any more.")
			String owner,
			@Schema(description = "The access level of the OpenCelium user who lists: view, execute, edit, delete or"
					+ " admin.") String access) {

		static ListItem of(GlobalVariableListItem item) {
			return new ListItem(item.key(), item.name(), item.valueJson(), item.description(), item.workflows(),
					item.secret(), item.addresses(), item.owner(), item.access().name().toLowerCase(Locale.ROOT));
		}

		/**
		 * Without the name, the value, the description, the workflow limit, the addresses and the owner: Spring writes a
		 * response body to the log.
		 */
		@Override
		public String toString() {
			return "ListItem[key=" + key + ", access=" + access + "]";
		}

	}

	/**
	 * The form of the body of a make in the OpenAPI document; the endpoint reads the body as a map, so that it can name
	 * each incorrect field.
	 *
	 * @param name        the name
	 * @param value       the value
	 * @param description the description
	 * @param workflows   the workflow keys of the workflow limit
	 * @param secret      {@code true} for a secret global variable
	 * @param addresses   the addresses of the secret
	 */
	@Schema(name = "GlobalVariableMake", description = "The body of the make of a global variable. The body has no other"
			+ " field.")
	record MakeForm(@Schema(description = "The name: 1 to " + FieldRules.NAME_MAX_LENGTH + " characters, first an ASCII"
			+ " letter, and then only ASCII letters, digits, _ and -. It is unique in the tenant, and the comparison is"
			+ " not case-sensitive.", requiredMode = Schema.RequiredMode.REQUIRED) String name,
			@Schema(description = "The value, any JSON value, also null. It has " + FieldRules.VALUE_MAX_LEVELS
					+ " levels or less. A number has " + FieldRules.VALUE_MAX_DIGITS + " digits or less and an exponent"
					+ " that the database keeps without a change of the digits: core refuses 1E+6144. A text and a"
					+ " key have no half of a surrogate pair, and a key does not hold the character U+0000. The value of"
					+ " a secret global variable is a text of 1 character or more, but not " + FieldRules.SECRET_MASK
					+ ".",
					requiredMode = Schema.RequiredMode.REQUIRED) Object value,
			@Schema(description = "A text of " + FieldRules.DESCRIPTION_MAX_LENGTH + " characters or less without half"
					+ " of a surrogate pair, or null.")
			String description,
			@ArraySchema(minItems = 1, maxItems = WorkflowLimitRules.MAX_WORKFLOWS,
					arraySchema = @Schema(description = "The workflow limit: the keys of the only workflows that can use"
							+ " the global variable. The OpenCelium user must have access to each workflow. The workflow"
							+ " limit gives nobody an access level. Without the field, and with null, each workflow can"
							+ " use the global variable."))
			List<String> workflows,
			@Schema(description = "True for a secret global variable. Without the field, and with null, the global"
					+ " variable is not secret.") Boolean secret,
			@ArraySchema(minItems = 1, maxItems = AddressRules.MAX_ADDRESSES,
					arraySchema = @Schema(description = "The addresses that a request can send the secret to. They are"
							+ " necessary for a secret global variable, and not permitted for another one, which can have"
							+ " null. An address is only the scheme http or https, a host of "
							+ ProxyAddress.MAX_HOST_LENGTH + " characters or less and, optionally, a port, for"
							+ " example https://chat.example.com. Without a port, the default port of the scheme"
							+ " applies."))
			List<String> addresses) {

	}

}
