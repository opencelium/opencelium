package io.opencelium.core.connector.edit;

import java.util.List;
import java.util.Map;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.HttpHeaders;
import org.springframework.http.InvalidMediaTypeException;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.config.ApiDocs;
import io.opencelium.core.config.ApiPath;
import io.opencelium.core.config.ApiProblem;
import io.opencelium.core.config.IfMatch;
import io.opencelium.core.connector.shared.ConnectorBodyLimitAdvice;
import io.opencelium.core.connector.shared.ConnectorError;
import io.opencelium.core.connector.shared.ConnectorErrors;
import io.opencelium.core.connector.shared.ConnectorResponse;
import io.opencelium.core.connector.shared.FieldRules;
import io.opencelium.core.connector.shared.ProxyForm;

/**
 * The endpoints that change a connector of an OpenCelium user: the change of its name, its description and its time
 * limit, and the change of its values, its TLS certificate check and its proxy, each with the revision number that the
 * HTTP client read. Each endpoint makes 1 call of {@link ConnectorChangeService}, which holds the rules, and changes
 * the result into a response. A session JWT is sufficient. A change needs the access level {@code edit} on the connector,
 * which the owner and the tenant admin have. An OpenCelium user without an access level on a connector gets the same
 * response as for a key that no connector has. An access level that is too low is a refusal of the access control, which
 * the endpoint does not catch, so that the access-denied handler of the security chain answers it with the status code
 * 403 and the error {@code access-denied}.
 * <p>
 * Each change takes the header {@code If-Match} with the revision number that the HTTP client read, for example
 * {@code "3"}, and the body of the fields that change, with the media type {@code application/merge-patch+json} or
 * {@code application/json}. A body that core cannot read, a body above 256 KB and a body that no JSON converter reads
 * get their response from {@code shared.ConnectorBodyRefusalAdvice}, before core reads the connector. The JSON
 * converter reads each media type with the suffix {@code +json}, so the endpoint itself refuses a body with a media type
 * other than the 2, with the error {@code unsupported-media-type}, before it calls the service. The response has the
 * status code 200, the read form of the changed connector, and the next revision number in the header {@code ETag}. A
 * change that removes the result of the last test of the connector, which is each change of the values and a change of
 * the time limit, also ends the connector session of the connector and deletes the secrets of its kept values.
 * <p>
 * The change of the values also needs the access level {@code view} on the invoker of the connector. Without it, the
 * response is the error {@code invoker-not-found} with the invoker key, before the revision number and the body are
 * examined.
 */
@RestController
@Tag(name = "Connector changes", description = "The change of the fields and of the values of a connector. A change"
		+ " needs the access level edit on the connector and the revision number that the HTTP client read. The change"
		+ " of the values also needs the access level view on the invoker.")
class ConnectorEditController {

	private static final String KEY_PATH = ApiPath.PREFIX + "/connectors/{key}";

	/** The media type of a JSON merge patch, which the change of the fields accepts besides JSON. */
	private static final String MERGE_PATCH_JSON = "application/merge-patch+json";

	/** The only media types of the body of a change; the JSON converter of Spring also reads each other +json type. */
	private static final List<MediaType> BODY_TYPES = List.of(MediaType.parseMediaType(MERGE_PATCH_JSON),
			MediaType.APPLICATION_JSON);

	private final ConnectorChangeService changes;

	ConnectorEditController(ConnectorChangeService changes) {
		this.changes = changes;
	}

	/**
	 * The change of the fields: the body is a JSON merge patch of the name, the description and the time limit, and the
	 * header {@code If-Match} gives the revision number that the HTTP client read. The status codes come in this order:
	 * 404 of the connector, 403, 428 and 412 of the revision number, and then 400 of the body.
	 */
	@PatchMapping(KEY_PATH)
	@Operation(summary = "Change the fields of a connector",
			description = "A JSON merge patch of the connector name, the description and the time limit. A field that"
					+ " the body does not have stays as it is. A field with null removes the description and gives the"
					+ " time limit its default, and the name cannot be null. The invoker, the values and the TLS"
					+ " certificate check do not change here. A new time limit removes the result of the last test of"
					+ " the connector and ends its connector session, which deletes the secrets of its kept values, and"
					+ " a new name or description keeps both. The response is the read form of the changed connector.",
			requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
					description = "The fields that change. The body has no other field.",
					content = { @Content(mediaType = MERGE_PATCH_JSON,
							schema = @Schema(implementation = FieldsForm.class)),
							@Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
									schema = @Schema(implementation = FieldsForm.class)) }))
	@Parameter(name = HttpHeaders.IF_MATCH, in = ParameterIn.HEADER, required = true,
			schema = @Schema(type = "string"), description = "The revision number that the HTTP client read, as the"
					+ " strong entity tag of the header ETag of the read, for example \"3\". The value * is not"
					+ " permitted.")
	@ApiResponse(responseCode = "200", description = "Core keeps the change: the read form of the changed connector."
			+ " The header ETag is the next revision number.",
			content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
					schema = @Schema(implementation = ConnectorResponse.class)))
	@ApiResponse(responseCode = "400", description = "invalid-connector: a field of the body breaks a rule, or the body"
			+ " has a field outside the change, for example invoker, values or tlsCertificateCheck. The field errors"
			+ " names each field with a problem code: unknown-field, missing-field, wrong-type, outside-limits or"
			+ " control-character. invalid-connector-body: the body is not 1 JSON object.",
			content = @Content(mediaType = ApiDocs.PROBLEM_JSON,
					schema = @Schema(allOf = { ApiProblem.class, ConnectorErrors.class })))
	@ApiResponse(responseCode = "403", description = "access-denied: the OpenCelium user has an access level below"
			+ " edit on the connector.")
	@ApiResponse(responseCode = "404", description = "connector-not-found: no connector has the key, or the"
			+ " OpenCelium user has no access level on it.")
	@ApiResponse(responseCode = "409", description = "connector-name-in-use: another connector of the owner has the new"
			+ " connector name. The comparison is not case-sensitive. A change of only the case of the name of the"
			+ " same connector is permitted.")
	@ApiResponse(responseCode = "412", description = "revision-mismatch: the header If-Match is not the revision number"
			+ " of the connector. Another write changed the connector, or the header is wrong. Read the connector"
			+ " again.")
	@ApiResponse(responseCode = "413", description = "body-too-large: the body is larger than "
			+ ConnectorBodyLimitAdvice.MAX_BODY_BYTES + " bytes.")
	@ApiResponse(responseCode = "415", description = "unsupported-media-type: the body does not have the media type"
			+ " application/merge-patch+json or application/json.")
	@ApiResponse(responseCode = "428", description = "revision-required: the request has no header If-Match, or the"
			+ " header is *.")
	ResponseEntity<?> changeFields(@AuthenticationPrincipal UserPrincipal principal,
			@Parameter(description = "The connector key.") @PathVariable String key,
			@Parameter(hidden = true) @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) String ifMatch,
			@Parameter(hidden = true) @RequestHeader(name = HttpHeaders.CONTENT_TYPE, required = false) String contentType,
			@Parameter(hidden = true) @RequestBody FieldsChangeBody body) {
		if (!hasBodyType(contentType)) {
			return ConnectorError.UNSUPPORTED_MEDIA_TYPE.response();
		}
		return respond(changes.changeFields(principal, key, IfMatch.of(ifMatch), body));
	}

	/**
	 * The change of the values: the body is a JSON merge patch of the values of the items, of the TLS certificate check
	 * and of the proxy, and the header {@code If-Match} gives the revision number that the HTTP client read. The status
	 * codes come in this order: 404 of the connector, 403, 404 of the invoker, 428 and 412 of the revision number, and
	 * then 400 of the body and of the values.
	 */
	@PatchMapping(KEY_PATH + "/values")
	@Operation(summary = "Change the values of a connector",
			description = "A JSON merge patch of the values of the items, of the TLS certificate check, of the"
					+ " acceptance of the addresses and of the proxy. A text replaces the value of its item, and null"
					+ " removes it. The field proxy gives the full proxy of the connector, with the mode inherit, own"
					+ " or none; a change to inherit or none deletes the proxy password, and null is inherit. A change"
					+ " without the field proxy keeps the proxy. An item that the body does not name keeps its value,"
					+ " and a field that the body does not have stays as it is. A public item without a value gets"
					+ " the default value of the invoker. A value in the secret storage stays there, and a new text"
					+ " follows the access that its item has now."
					+ " Core deletes each replaced or removed secret. With acceptAddresses true, core sets the"
					+ " accepted addresses of the connector again, from the requests of the invoker as it is now and"
					+ " the public values after the change. Without it, the accepted addresses stay, also after a new"
					+ " public value. A change needs the access level edit on the connector and the access level view"
					+ " on the invoker. A change by an OpenCelium user who is not the owner, for example the tenant"
					+ " admin, must give each kept credential again, as a text or as null, when it changes a value,"
					+ " turns the TLS certificate check off, accepts an address that the connector lacks, or sends the"
					+ " requests through another proxy: a change to inherit from another mode, a change to own from"
					+ " another mode, or another proxy URL. A public value counts when its text changes; a protected"
					+ " value, or a value in the secret storage, counts each time the body gives it. The proxy"
					+ " password is not a kept credential. The owner gives none again, except for a connector that it"
					+ " got at the delete of another OpenCelium user: the owner then gives each kept credential again"
					+ " too, until 1 change of the values gave each of them. A change that turns the TLS certificate"
					+ " check off writes 1 line to the application log. Each change removes the result of"
					+ " the last test of the connector and ends its connector session, which deletes the secrets of its"
					+ " kept values. The response is the read form of the changed connector.",
			requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
					description = "The fields that change. The body has no other field.",
					content = { @Content(mediaType = MERGE_PATCH_JSON,
							schema = @Schema(implementation = ValuesForm.class)),
							@Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
									schema = @Schema(implementation = ValuesForm.class)) }))
	@Parameter(name = HttpHeaders.IF_MATCH, in = ParameterIn.HEADER, required = true,
			schema = @Schema(type = "string"), description = "The revision number that the HTTP client read, as the"
					+ " strong entity tag of the header ETag of the read, for example \"3\". The value * is not"
					+ " permitted.")
	@ApiResponse(responseCode = "200", description = "Core keeps the change: the read form of the changed connector."
			+ " The header ETag is the next revision number.",
			content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
					schema = @Schema(implementation = ConnectorResponse.class)))
	@ApiResponse(responseCode = "400", description = "invalid-connector: the body has a field outside the change, for"
			+ " example name, invoker or timeoutSeconds, a field has the wrong JSON type, a field of the proxy breaks"
			+ " a rule, an item breaks a value rule, or the change does not give each kept credential again. The"
			+ " field errors names each field or item with a problem code. A field has one of unknown-field and"
			+ " wrong-type. A field of the proxy is named proxy.mode, proxy.url, proxy.username or proxy.password,"
			+ " and has one of unknown-field, missing-field, wrong-type, outside-limits, control-character,"
			+ " wrong-form and mask-value. A new proxy URL with a proxy username must give the proxy password again"
			+ " when the connector keeps one, also from the owner: proxy.password is then missing-field. An item has"
			+ " one of"
			+ " unknown-item, private-item, not-text, empty-value, mask-value, missing-value and kept-credential."
			+ " invalid-connector-body: the body is not 1 JSON object. Core keeps nothing.",
			content = @Content(mediaType = ApiDocs.PROBLEM_JSON,
					schema = @Schema(allOf = { ApiProblem.class, ConnectorErrors.class })))
	@ApiResponse(responseCode = "403", description = "access-denied: the OpenCelium user has an access level below"
			+ " edit on the connector.")
	@ApiResponse(responseCode = "404", description = "connector-not-found: no connector has the key, or the"
			+ " OpenCelium user has no access level on it. invoker-not-found: no invoker has the invoker key of the"
			+ " connector, or the OpenCelium user has no access level view on it. The field keys has the invoker key.")
	@ApiResponse(responseCode = "412", description = "revision-mismatch: the header If-Match is not the revision number"
			+ " of the connector. Another write changed the connector, or the header is wrong. Read the connector"
			+ " again.")
	@ApiResponse(responseCode = "413", description = "body-too-large: the body is larger than "
			+ ConnectorBodyLimitAdvice.MAX_BODY_BYTES + " bytes.")
	@ApiResponse(responseCode = "415", description = "unsupported-media-type: the body does not have the media type"
			+ " application/merge-patch+json or application/json.")
	@ApiResponse(responseCode = "428", description = "revision-required: the request has no header If-Match, or the"
			+ " header is *.")
	ResponseEntity<?> changeValues(@AuthenticationPrincipal UserPrincipal principal,
			@Parameter(description = "The connector key.") @PathVariable String key,
			@Parameter(hidden = true) @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) String ifMatch,
			@Parameter(hidden = true) @RequestHeader(name = HttpHeaders.CONTENT_TYPE, required = false) String contentType,
			@Parameter(hidden = true) @RequestBody ValuesChangeBody body) {
		if (!hasBodyType(contentType)) {
			return ConnectorError.UNSUPPORTED_MEDIA_TYPE.response();
		}
		return respond(changes.changeValues(principal, key, IfMatch.of(ifMatch), body));
	}

	private static ResponseEntity<?> respond(ChangeResult result) {
		return switch (result) {
			case ChangeResult.Changed changed -> ResponseEntity.ok()
				.eTag(strongEntityTag(changed.connector().revision()))
				.body(ConnectorResponse.of(changed.connector()));
			case ChangeResult.Invalid invalid -> ConnectorError.INVALID_CONNECTOR
				.responseWithErrors(invalid.errors().stream().map(ConnectorError.Entry::of).toList());
			case ChangeResult.InvalidValues invalid -> ConnectorError.INVALID_CONNECTOR
				.responseWithErrors(invalid.errors().stream().map(ConnectorError.Entry::of).toList());
			case ChangeResult.NotFound _ -> ConnectorError.CONNECTOR_NOT_FOUND.response();
			case ChangeResult.InvokerNotFound notFound -> ConnectorError.INVOKER_NOT_FOUND
				.response(List.of(notFound.invokerKey()));
			case ChangeResult.NameInUse _ -> ConnectorError.CONNECTOR_NAME_IN_USE.response();
			case ChangeResult.RevisionRequired _ -> ConnectorError.REVISION_REQUIRED.response();
			case ChangeResult.RevisionMismatch _ -> ConnectorError.REVISION_MISMATCH.response();
		};
	}

	/**
	 * A media type with a parameter, for example a character set, has the same type and subtype. A media type that is
	 * not valid has none of the accepted ones.
	 */
	private static boolean hasBodyType(String contentType) {
		try {
			MediaType type = contentType == null ? null : MediaType.parseMediaType(contentType);
			return BODY_TYPES.stream().anyMatch(accepted -> accepted.equalsTypeAndSubtype(type));
		}
		catch (InvalidMediaTypeException invalid) {
			return false;
		}
	}

	/** Spring keeps a value that starts and ends with a quote as it is, so the header gets exactly this text. */
	private static String strongEntityTag(long revision) {
		return "\"" + revision + "\"";
	}

	/**
	 * The form of the body of a change of the fields in the OpenAPI document; the endpoint reads the body as a
	 * {@link FieldsChangeBody}.
	 *
	 * @param name           the connector name
	 * @param description    the description
	 * @param timeoutSeconds the time limit of 1 request
	 */
	@Schema(name = "ConnectorFieldsChange", description = "The fields of a connector that change. A field that is not"
			+ " in the body stays as it is. The body has no other field.")
	record FieldsForm(@Schema(description = "The new connector name: " + FieldRules.NAME_MAX_LENGTH + " characters or"
			+ " less, without a control character. It cannot be null. It is unique for each owner, and the comparison"
			+ " is not case-sensitive.") String name,
			@Schema(description = "The new description: a text of " + FieldRules.DESCRIPTION_MAX_LENGTH
					+ " characters or less, or null to remove it.") String description,
			@Schema(description = "The new time limit of 1 request to the external system, in seconds, or null for the"
					+ " default.", minimum = "" + FieldRules.TIMEOUT_MIN_SECONDS,
					maximum = "" + FieldRules.TIMEOUT_MAX_SECONDS,
					defaultValue = "" + FieldRules.DEFAULT_TIMEOUT_SECONDS) Integer timeoutSeconds) {

	}

	/**
	 * The form of the body of a change of the values in the OpenAPI document; the endpoint reads the body as a
	 * {@link ValuesChangeBody}.
	 *
	 * @param values              1 text or null for each item name
	 * @param tlsCertificateCheck {@code false} stops the check of the TLS certificate
	 * @param acceptAddresses     {@code true} sets the accepted addresses again
	 * @param proxy               the full proxy of the connector after the change
	 */
	@Schema(name = "ConnectorValuesChange", description = "The values, the TLS certificate check, the acceptance of"
			+ " the addresses and the proxy of a connector that change. A field that is not in the body stays as it"
			+ " is. The body has no other field.")
	record ValuesForm(@Schema(description = "1 text with 1 character or more for each public or protected item of the"
			+ " invoker that changes, by item name, or null to remove the value of the item. A private item gets no"
			+ " value. A public item without a value gets the default value of the invoker. A protected value is not"
			+ " ****. An item that is not in the object keeps its value.") Map<String, String> values,
			@Schema(description = "False stops the check of the TLS certificate of the external system. Null gives the"
					+ " default true.", defaultValue = "true") Boolean tlsCertificateCheck,
			@Schema(description = "True sets the accepted addresses of the connector again, from the requests of the"
					+ " invoker as it is now and the public values after the change. False, null and no field keep the"
					+ " accepted addresses.", defaultValue = "false") Boolean acceptAddresses,
			@Schema(description = "The full proxy of the connector after the change. Null is the mode inherit, and no"
					+ " field keeps the stored proxy.") ProxyForm proxy) {

	}

}
