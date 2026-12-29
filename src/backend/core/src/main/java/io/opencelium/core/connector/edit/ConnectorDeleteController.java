package io.opencelium.core.connector.edit;

import java.util.List;
import java.util.Optional;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.config.ApiDocs;
import io.opencelium.core.config.ApiPath;
import io.opencelium.core.connector.shared.ConnectorBodyLimitAdvice;
import io.opencelium.core.connector.shared.ConnectorError;
import io.opencelium.core.connector.store.ConnectorService;

@RestController
@Tag(name = "Connector deletes", description = "The delete of 1 connector or of a list of connectors. A delete needs the"
		+ " access level delete on each connector, and core deletes the secrets of a deleted connector from the secret"
		+ " storage.")
class ConnectorDeleteController {

	private static final String KEY_PATH = ApiPath.PREFIX + "/connectors/{key}";

	private static final String DELETE_PATH = ApiPath.PREFIX + "/connectors/delete";

	private final ConnectorService connectors;

	ConnectorDeleteController(ConnectorService connectors) {
		this.connectors = connectors;
	}

	@DeleteMapping(KEY_PATH)
	@Operation(summary = "Delete a connector",
			description = "Deletes 1 connector and then each secret of its protected values from the secret storage, and"
					+ " each secret of the kept values of its connector session, which the delete ends with the connector."
					+ " It needs the access level delete on the connector: as the owner, through an ACL entry of delete or"
					+ " admin, or through the permission rule tenant admin."
					+ " The request has no header If-Match. A secret that core cannot delete stays in the secret"
					+ " storage, and no connector names it. The delete is complete then, and core writes 1 warning to"
					+ " the application log with the connector key and the number of such secrets."
					+ ApiDocs.DELETED_SENDER)
	@ApiResponse(responseCode = "204", description = "The connector is deleted, with its secrets.")
	@ApiResponse(responseCode = "403", description = "access-denied: the OpenCelium user has an access level below"
			+ " delete on the connector." + ApiDocs.INACTIVE_SENDER)
	@ApiResponse(responseCode = "404", description = "connector-not-found: no connector has the key, or the"
			+ " OpenCelium user has no access level on it.")
	ResponseEntity<?> delete(@AuthenticationPrincipal UserPrincipal principal,
			@Parameter(description = "The connector key.") @PathVariable String key) {
		return connectors.delete(principal, key) ? ResponseEntity.noContent().build()
				: ConnectorError.CONNECTOR_NOT_FOUND.response();
	}

	@PostMapping(DELETE_PATH)
	@Operation(summary = "Delete a list of connectors",
			description = "Deletes each connector of the list with its secrets, also the secrets of the kept values of"
					+ " its connector session, or none: an unknown key or a refusal"
					+ " of 1 connector deletes no connector. Each connector needs the access level delete. A key that"
					+ " the body names 2 times counts 1 time. The request has no header If-Match. Core reads the body"
					+ " whatever its media type is, when the header Content-Type is a valid media type. A secret that"
					+ " core cannot delete stays in the secret storage, and no connector names it. The delete is"
					+ " complete then, and core writes 1 warning to the application log with the connector key and the"
					+ " number of such secrets." + ApiDocs.DELETED_SENDER,
			requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
					description = "The connectors to delete.",
					content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
							schema = @Schema(implementation = DeleteForm.class))))
	@ApiResponse(responseCode = "204", description = "Each connector of the list is deleted, with its secrets. A"
			+ " connector whose access level drops below delete during the request stays as it is, and core deletes"
			+ " the others.")
	@ApiResponse(responseCode = "400", description = "invalid-delete-request: the body is not {\"keys\": [...]} with 1"
			+ " to " + ConnectorBodyLimitAdvice.MAX_DELETE_KEYS + " connector keys.")
	@ApiResponse(responseCode = "403", description = "access-denied: the OpenCelium user has an access level below"
			+ " delete on a connector of the list. The field keys names these connectors." + ApiDocs.INACTIVE_SENDER)
	@ApiResponse(responseCode = "404", description = "connector-not-found: no connector has a key of the list, or the"
			+ " OpenCelium user has no access level on it. The field keys names these keys.")
	@ApiResponse(responseCode = "413", description = "body-too-large: the body is larger than "
			+ ConnectorBodyLimitAdvice.MAX_BODY_BYTES + " bytes.")
	@ApiResponse(responseCode = "415", description = "unsupported-media-type: the header Content-Type is not a valid"
			+ " media type.")
	ResponseEntity<?> deleteList(@AuthenticationPrincipal UserPrincipal principal,
			@Parameter(hidden = true) @RequestBody(required = false) byte[] body) {
		Optional<DeleteRequest> request = DeleteRequest.read(body == null ? new byte[0] : body);
		if (request.isEmpty()) {
			return ConnectorError.INVALID_DELETE_REQUEST.response();
		}
		List<String> unknown = connectors.deleteMany(principal, request.get().keys());
		return unknown.isEmpty() ? ResponseEntity.noContent().build()
				: ConnectorError.CONNECTOR_NOT_FOUND.response(unknown);
	}

	@Schema(name = "ConnectorDelete", description = "The connectors of a delete.")
	record DeleteForm(@ArraySchema(minItems = 1, maxItems = ConnectorBodyLimitAdvice.MAX_DELETE_KEYS,
			arraySchema = @Schema(description = "The connector keys.")) List<String> keys) {

	}

}
