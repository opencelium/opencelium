package io.opencelium.core.connector.access;

import java.io.IOException;
import java.io.InputStream;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RestController;

import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.config.ApiPath;

/**
 * The endpoints of the access of a connector: the read of its owner and its ACL entries, and the change of 1 ACL
 * entry. A session JWT is sufficient, and the access level {@code admin} on the connector is necessary.
 */
@RestController
@Tag(name = "Connector access", description = "The ACL of a connector: the access levels of other OpenCelium users on"
		+ " it. The access levels are view, execute, edit, delete and admin, each with the rights of the levels before"
		+ " it. The owner always has admin. Both endpoints need the access level admin.")
class ConnectorAccessController {

	private static final String ACCESS_PATH = ApiPath.PREFIX + "/connectors/{key}/access";

	@GetMapping(ACCESS_PATH)
	@Operation(summary = "Read the access of a connector",
			description = "Gives the owner and the ACL entries of the connector. An entry names only a username.")
	@ApiResponse(responseCode = "200", description = "The owner and the ACL entries of the connector.")
	@ApiResponse(responseCode = "403", description = "access-denied: the OpenCelium user has an access level below"
			+ " admin on the connector.")
	@ApiResponse(responseCode = "404", description = "connector-not-found: no connector has the key, or the"
			+ " OpenCelium user has no access level on it.")
	ResponseEntity<?> read(@AuthenticationPrincipal UserPrincipal principal,
			@Parameter(description = "The connector key.") @PathVariable String key) {
		throw new UnsupportedOperationException();
	}

	@PutMapping(ACCESS_PATH)
	@Operation(summary = "Change 1 ACL entry of a connector",
			description = "Sets the access level of 1 OpenCelium user, or of each OpenCelium user of the tenant, on the"
					+ " connector. The level none removes the entry.")
	@ApiResponse(responseCode = "200", description = "The owner and the ACL entries of the connector.")
	@ApiResponse(responseCode = "400", description = "invalid-access-request: the body has another form, the user is"
			+ " empty, the level is not view, execute, edit, delete, admin or none, or everyone has the level admin."
			+ " unknown-user: no OpenCelium user of the tenant has the text as its username or its email."
			+ " ambiguous-user: the text is the username of 1 OpenCelium user and the email of another."
			+ " owner-access-entry: the entry names the owner, who always has admin.")
	@ApiResponse(responseCode = "403", description = "access-denied: the OpenCelium user has an access level below"
			+ " admin on the connector.")
	@ApiResponse(responseCode = "404", description = "connector-not-found: no connector has the key, or the"
			+ " OpenCelium user has no access level on it.")
	ResponseEntity<?> share(@AuthenticationPrincipal UserPrincipal principal,
			@Parameter(description = "The connector key.") @PathVariable String key,
			@Parameter(hidden = true) InputStream body) throws IOException {
		throw new UnsupportedOperationException();
	}

}
