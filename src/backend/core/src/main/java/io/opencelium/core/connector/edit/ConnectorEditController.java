package io.opencelium.core.connector.edit;

import java.util.List;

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

/**
 * The endpoints that change a connector of an OpenCelium user: the change of its name, its description and its time
 * limit with the revision number that the HTTP client read. Each endpoint makes 1 call of
 * {@link ConnectorChangeService}, which holds the rules, and changes the result into a response. A session JWT is
 * sufficient. A change needs the access level {@code edit} on the connector, which the owner and the tenant admin have.
 * An OpenCelium user without an access level on a connector gets the same response as for a key that no connector has.
 * An access level that is too low is a refusal of the access control, which the endpoint does not catch, so that the
 * access-denied handler of the security chain answers it with the status code 403 and the error {@code access-denied}.
 * <p>
 * The change of the fields takes the header {@code If-Match} with the revision number that the HTTP client read, for
 * example {@code "3"}, and the body of the fields that change, with the media type
 * {@code application/merge-patch+json} or {@code application/json}. A body that core cannot read, a body above 256 KB
 * and a body that no JSON converter reads get their response from {@code shared.ConnectorBodyRefusalAdvice}, before
 * core reads the connector. The JSON converter reads each media type with the suffix {@code +json}, so the endpoint
 * itself refuses a body with a media type other than the 2, with the error {@code unsupported-media-type}, before it
 * calls the service. The response has the status code 200, the read form of the changed connector, and the next
 * revision number in the header {@code ETag}.
 */
@RestController
@Tag(name = "Connector changes", description = "The change of the fields of a connector. A change needs the access"
		+ " level edit on the connector and the revision number that the HTTP client read.")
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
					+ " certificate check do not change here. The response is the read form of the changed connector.",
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
			@Parameter(hidden = true) @RequestHeader HttpHeaders headers,
			@Parameter(hidden = true) @RequestBody FieldsChangeBody body) {
		if (!hasBodyType(headers)) {
			return ConnectorError.UNSUPPORTED_MEDIA_TYPE.response();
		}
		return switch (changes.changeFields(principal, key, ifMatch(headers), body)) {
			case ChangeResult.Changed changed -> ResponseEntity.ok()
				.eTag(strongEntityTag(changed.connector().revision()))
				.body(ConnectorResponse.of(changed.connector()));
			case ChangeResult.Invalid invalid -> ConnectorError.INVALID_CONNECTOR
				.responseWithErrors(invalid.errors().stream().map(ConnectorError.Entry::of).toList());
			case ChangeResult.NotFound _ -> ConnectorError.CONNECTOR_NOT_FOUND.response();
			case ChangeResult.NameInUse _ -> ConnectorError.CONNECTOR_NAME_IN_USE.response();
			case ChangeResult.RevisionRequired _ -> ConnectorError.REVISION_REQUIRED.response();
			case ChangeResult.RevisionMismatch _ -> ConnectorError.REVISION_MISMATCH.response();
		};
	}

	/**
	 * A media type with a parameter, for example a character set, has the same type and subtype. A media type that is
	 * not valid has none of the accepted ones.
	 */
	private static boolean hasBodyType(HttpHeaders headers) {
		try {
			MediaType type = headers.getContentType();
			return BODY_TYPES.stream().anyMatch(accepted -> accepted.equalsTypeAndSubtype(type));
		}
		catch (InvalidMediaTypeException invalid) {
			return false;
		}
	}

	/** The header {@code If-Match} as 1 value: 2 header lines have the same meaning as a list in 1 line. */
	private static IfMatch ifMatch(HttpHeaders headers) {
		List<String> values = headers.get(HttpHeaders.IF_MATCH);
		return IfMatch.of(values == null ? null : String.join(", ", values));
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

}
