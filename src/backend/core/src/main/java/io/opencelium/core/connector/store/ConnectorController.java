package io.opencelium.core.connector.store;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonInclude;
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
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.authz.MemberOnly;
import io.opencelium.core.authz.TenantAdminOnly;
import io.opencelium.core.config.ApiDocs;
import io.opencelium.core.config.ApiPath;
import io.opencelium.core.config.ApiProblem;
import io.opencelium.core.connector.shared.ConnectorBodyLimitAdvice;
import io.opencelium.core.connector.shared.ConnectorError;
import io.opencelium.core.connector.shared.ConnectorErrors;
import io.opencelium.core.connector.shared.ConnectorResponse;
import io.opencelium.core.connector.shared.FieldRules;
import io.opencelium.core.connector.shared.ProxyForm;
import io.opencelium.core.connector.shared.TestResultResponse;

/**
 * The endpoints of the connectors of an OpenCelium user. Each endpoint makes 1 call of {@link ConnectorService}, which
 * holds the rules, and changes the result into a response. A session JWT is sufficient, except for the make: it needs
 * the permission rule "member", which an OpenCelium user with the role {@code MEMBER} or the role {@code ADMIN} passes.
 * An OpenCelium user without a role gets the status code 403 and the error {@code access-denied}, and a sender that was
 * deleted after its login gets the answer to a request without a valid token, the status code 401. In both cases core
 * keeps no connector and no secret.
 * <p>
 * The read takes the connector key from the path and gives the status code 200, the read form of the connector, and
 * its revision number in the header {@code ETag}. A connector key that no connector has and the key of a connector
 * without an access level for the OpenCelium user get the same response, the status code 404 and the error
 * {@code connector-not-found}.
 * <p>
 * The make takes the JSON body of the body table and gives the status code 201, the read form of the new connector,
 * and the revision number 1 in the header {@code ETag}. A body that core cannot read, a body above 256 KB and a body
 * with another media type get their response from {@code shared.ConnectorBodyRefusalAdvice}. An unexpected error, also
 * of the form of the response after core kept the connector, gets the error response {@code make-failed}. The log line
 * and the response name no value of the body, because the text of an exception can hold one: the log line holds only
 * the class of the exception.
 * <p>
 * The list gives the status code 200 and a JSON array without pages, with 1 entry for each connector that the
 * OpenCelium user owns or that is shared with the user. An entry has the connector key, the connector name, the
 * description, the invoker key, the username of the owner, the access level of the OpenCelium user who lists and the
 * result of the last test of the connector, and no value of the connector. The query parameter {@code all} with the
 * only value {@code true} gives the tenant admin the same list for each connector of the tenant, and another
 * OpenCelium user gets the status code 403.
 */
@RestController
@Tag(name = "Connectors", description = "The connectors that an OpenCelium user makes from an invoker with the values"
		+ " of its items. A protected value goes to the secret storage, and the field values shows it"
		+ " as ****.")
class ConnectorController {

	static final String PATH = ApiPath.PREFIX + "/connectors";

	/** The query parameter of the list of each connector of the tenant, with its only value. */
	private static final String ALL_CONNECTORS = "all=true";

	private static final Log log = LogFactory.getLog(ConnectorController.class);

	private final ConnectorService connectors;

	ConnectorController(ConnectorService connectors) {
		this.connectors = connectors;
	}

	@MemberOnly
	@PostMapping(PATH)
	@Operation(summary = "Make a connector",
			description = "Makes a connector from an invoker with the values of its items. The OpenCelium user needs"
					+ " the access level view on the invoker, and is the owner of the connector. Core keeps the value"
					+ " of each protected item in the secret storage and the value of each public item in the"
					+ " connector. A public item without a value gets the default value of the invoker. Core also sets"
					+ " the accepted addresses of the connector: the address of each request of the invoker, with the"
					+ " public values. The field proxy gives the proxy of the connector: inherit (the global proxy of"
					+ " the tenant), own or none; a make without it gets inherit. Core keeps the proxy password in the"
					+ " secret storage. The response is the read form of the new connector, with the revision number 1"
					+ " in the header ETag. A request that breaks a rule keeps nothing. A sender that was deleted after"
					+ " its login gets the answer to a request without a valid token.",
			requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
					description = "The connector: the name, the invoker key, the values of the items and the proxy."
							+ " The body has no other field.",
					content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
							schema = @Schema(implementation = MakeForm.class))))
	@ApiResponse(responseCode = "201", description = "The read form of the new connector. The header ETag is its"
			+ " revision number \"1\".",
			content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
					schema = @Schema(implementation = ConnectorResponse.class)))
	@ApiResponse(responseCode = "400", description = "invalid-connector: a field of the body breaks a rule of the body"
			+ " table, or an item breaks a value rule. The field errors names each field or item with a problem code."
			+ " A field has one of unknown-field, missing-field, wrong-type, outside-limits and control-character."
			+ " A field of the proxy is named proxy.mode, proxy.url, proxy.username or proxy.password, and has one of"
			+ " unknown-field, missing-field, wrong-type, outside-limits, control-character, wrong-form and"
			+ " mask-value. An item has one of unknown-item, private-item, not-text, empty-value, mask-value and"
			+ " missing-value. invalid-connector-body: the body is not 1 JSON object.",
			content = @Content(mediaType = ApiDocs.PROBLEM_JSON,
					schema = @Schema(allOf = { ApiProblem.class, ConnectorErrors.class })))
	@ApiResponse(responseCode = "404", description = "invoker-not-found: no invoker has the invoker key, or the"
			+ " OpenCelium user has no access level on it. The field keys has the invoker key.")
	@ApiResponse(responseCode = "409", description = "connector-name-in-use: the OpenCelium user has a connector with"
			+ " the connector name. The comparison is not case-sensitive. Core keeps no new secret.")
	@ApiResponse(responseCode = "413", description = "body-too-large: the body is larger than "
			+ ConnectorBodyLimitAdvice.MAX_BODY_BYTES + " bytes.")
	@ApiResponse(responseCode = "415", description = "unsupported-media-type: the body does not have the media type"
			+ " application/json.")
	@ApiResponse(responseCode = "500", description = "make-failed: the make ended with an unexpected error. Core can"
			+ " have kept the connector, or not.")
	ResponseEntity<?> make(@AuthenticationPrincipal UserPrincipal principal,
			@Parameter(hidden = true) @RequestBody MakeBody body) {
		try {
			return switch (connectors.make(principal, body)) {
				case MakeResult.Made made -> ResponseEntity.status(HttpStatus.CREATED)
					.eTag(strongEntityTag(made.connector().revision()))
					.body(ConnectorResponse.of(made.connector()));
				case MakeResult.Invalid invalid -> ConnectorError.INVALID_CONNECTOR
					.responseWithErrors(entriesOf(invalid));
				case MakeResult.InvokerNotFound notFound -> ConnectorError.INVOKER_NOT_FOUND
					.response(List.of(notFound.invokerKey()));
				case MakeResult.NameInUse inUse -> ConnectorError.CONNECTOR_NAME_IN_USE.response();
			};
		}
		catch (RuntimeException failure) {
			log.error("The make of a connector failed with an exception of the class " + failure.getClass().getName()
					+ ".");
			return ConnectorError.MAKE_FAILED.response();
		}
	}

	/**
	 * The response gives the revision number of the connector in the header {@code ETag}, as a strong entity tag. An
	 * unknown connector key and the key of a connector without an access level for the OpenCelium user give the same
	 * response.
	 */
	@GetMapping(PATH + "/{key}")
	@Operation(summary = "Read a connector",
			description = "Gives the read form of the connector to each OpenCelium user with the access level view or"
					+ " higher on it: as the owner, through an ACL entry, or through the permission rule tenant"
					+ " admin. The value of each protected item is ****. The values and the missing items follow the"
					+ " items that the invoker has now. The field session shows whether core keeps a valid value of a"
					+ " step item for the connector, and when the first of these values ends; it holds no value. The"
					+ " header ETag is the revision number of the connector, for example \"1\".")
	@ApiResponse(responseCode = "200", description = "The read form of the connector. The header ETag is its revision"
			+ " number.",
			content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
					schema = @Schema(implementation = ConnectorResponse.class)))
	@ApiResponse(responseCode = "404", description = "connector-not-found: no connector has the key, or the"
			+ " OpenCelium user has no access level on it.")
	ResponseEntity<?> read(@AuthenticationPrincipal UserPrincipal principal,
			@Parameter(description = "The connector key.") @PathVariable String key) {
		return connectors.read(principal, key)
			.<ResponseEntity<?>>map(found -> ResponseEntity.ok()
				.eTag(strongEntityTag(found.revision()))
				.body(ConnectorResponse.of(found)))
			.orElseGet(ConnectorError.CONNECTOR_NOT_FOUND::response);
	}

	/**
	 * The list is a JSON array without pages, with 1 entry for each connector that the OpenCelium user owns and for each
	 * connector that is shared with the user.
	 */
	@GetMapping(PATH)
	@Operation(summary = "List the connectors",
			description = "A JSON array without pages, in the order of the connector names, not case-sensitive: 1"
					+ " entry for each connector that the OpenCelium user owns, and for each connector with an ACL"
					+ " entry for the user or for each OpenCelium user. Connectors with names that differ only in upper"
					+ " case and lower case are in the order of the usernames of their owners. The tenant admin gets"
					+ " only the connectors that it owns or that are shared with it, and the query parameter all=true"
					+ " gives it each connector of the tenant. An entry has the access level of the OpenCelium user in"
					+ " the field access and the result of the last test in the field test, and no value of the"
					+ " connector.")
	@Parameter(name = "all", in = ParameterIn.QUERY, schema = @Schema(type = "string", allowableValues = "true"),
			description = "With the value true: the list of each connector of the tenant, in the same form. Only for"
					+ " the permission rule tenant admin, and another OpenCelium user gets 403 with the error"
					+ " access-denied. The field access of each entry is then the access level of the tenant admin.")
	@ApiResponse(responseCode = "200", description = "The connectors; an empty array when the OpenCelium user has"
			+ " none.",
			content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
					array = @ArraySchema(schema = @Schema(implementation = ListItem.class))))
	@ApiResponse(responseCode = "403", description = "access-denied: the query parameter all=true, and the OpenCelium"
			+ " user does not pass the permission rule tenant admin.")
	List<ListItem> list(@AuthenticationPrincipal UserPrincipal principal) {
		return connectors.list(principal).stream().map(ListItem::of).toList();
	}

	/**
	 * The list of each connector of the current tenant, in the form of {@link #list}, for the tenant admin only: the
	 * method security refuses another OpenCelium user with the status code 403. Only the query parameter {@code all}
	 * with the value {@code true} selects this list; without it, the tenant admin gets {@link #list}.
	 */
	@TenantAdminOnly
	@GetMapping(path = PATH, params = ALL_CONNECTORS)
	@Hidden
	List<ListItem> listAll(@AuthenticationPrincipal UserPrincipal principal) {
		return connectors.listAll(principal).stream().map(ListItem::of).toList();
	}

	/** Spring keeps a value that starts and ends with a quote as it is, so the header gets exactly this text. */
	private static String strongEntityTag(long revision) {
		return "\"" + revision + "\"";
	}

	/** The errors of the body table first, then the errors of the items. */
	private static List<ConnectorError.Entry> entriesOf(MakeResult.Invalid invalid) {
		List<ConnectorError.Entry> entries = new ArrayList<>();
		invalid.fields().forEach(error -> entries.add(ConnectorError.Entry.of(error)));
		invalid.items().forEach(error -> entries.add(ConnectorError.Entry.of(error)));
		return entries;
	}

	/**
	 * The JSON form of an entry of the list. Each field is in the entry, also a field without a value: {@code description}
	 * is {@code null} then.
	 *
	 * @param key         the connector key
	 * @param name        the connector name
	 * @param description the description, or {@code null}
	 * @param invoker     the invoker key
	 * @param owner       the username of the owner, or {@code null} when the owner does not exist any more
	 * @param access      the access level of the OpenCelium user who lists
	 * @param test        the result of the last test of the connector
	 */
	@JsonInclude(JsonInclude.Include.ALWAYS)
	@Schema(name = "ConnectorListItem", description = "A connector of the list. Each field is in the entry, also a"
			+ " field with null. The entry has no value of the connector.")
	record ListItem(@Schema(description = "The connector key.") String key,
			@Schema(description = "The connector name.") String name,
			@Schema(description = "The description of the connector, or null.") String description,
			@Schema(description = "The invoker key.") String invoker,
			@Schema(description = "The username of the owner, or null when the owner does not exist any more.")
			String owner,
			@Schema(description = "The access level of the OpenCelium user who lists: view, execute, edit, delete or"
					+ " admin.") String access,
			@Schema(description = "The result of the last test of the connector: not-tested with null in the other 3"
					+ " fields for a connector without a test result, and after a change of the values, of the proxy, of"
					+ " the time limit, of the TLS certificate check or of the invoker. A change of the name or of the"
					+ " description keeps the result.") TestResultResponse test) {

		static ListItem of(ConnectorListItem item) {
			return new ListItem(item.key(), item.name(), item.description(), item.invoker(), item.owner(),
					item.access(), TestResultResponse.of(item.test()));
		}

		/** Without the name, the description and the owner: Spring writes the body of a response to the log. */
		@Override
		public String toString() {
			return "ListItem[key=" + key + ", invoker=" + invoker + ", access=" + access + "]";
		}

	}

	/**
	 * The form of the body of a make in the OpenAPI document; the endpoint reads the body as a {@link MakeBody}.
	 *
	 * @param name                the connector name
	 * @param description         the description
	 * @param invoker             the invoker key
	 * @param timeoutSeconds      the time limit of 1 request
	 * @param tlsCertificateCheck {@code false} stops the check of the TLS certificate
	 * @param proxy               the proxy of the connector
	 * @param values              1 text for each item name
	 */
	@Schema(name = "ConnectorMake", description = "The body of the make of a connector. The body has no other field.")
	record MakeForm(@Schema(description = "The connector name: " + FieldRules.NAME_MAX_LENGTH + " characters or less,"
			+ " without a control character. It is unique for each owner, and the comparison is not case-sensitive.",
			requiredMode = Schema.RequiredMode.REQUIRED) String name,
			@Schema(description = "A text of " + FieldRules.DESCRIPTION_MAX_LENGTH + " characters or less.")
			String description,
			@Schema(description = "The invoker key. The OpenCelium user needs the access level view on the invoker.",
					requiredMode = Schema.RequiredMode.REQUIRED) String invoker,
			@Schema(description = "The time limit of 1 request to the external system, in seconds.",
					minimum = "" + FieldRules.TIMEOUT_MIN_SECONDS, maximum = "" + FieldRules.TIMEOUT_MAX_SECONDS,
					defaultValue = "" + FieldRules.DEFAULT_TIMEOUT_SECONDS) Integer timeoutSeconds,
			@Schema(description = "False stops the check of the TLS certificate of the external system.",
					defaultValue = "true") Boolean tlsCertificateCheck,
			@Schema(description = "The proxy of the connector. Without it, or with null, the mode is inherit.")
			ProxyForm proxy,
			@Schema(description = "1 text with 1 character or more for each public or protected item of the invoker, by"
					+ " item name. A private item gets no value. A public item without a value gets the default value"
					+ " of the invoker. A protected value is not ****.") Map<String, String> values) {

	}

}
