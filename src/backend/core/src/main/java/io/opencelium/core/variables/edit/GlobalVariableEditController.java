package io.opencelium.core.variables.edit;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.config.ApiPath;
import io.opencelium.core.variables.shared.GlobalVariableError;
import io.opencelium.core.variables.store.GlobalVariableService;

/**
 * The endpoint of the delete of a global variable. It makes 1 call of {@link GlobalVariableService}, which holds the
 * rules, and changes the result into a response. A session JWT is sufficient, and the delete takes no header
 * {@code If-Match}.
 * <p>
 * An OpenCelium user without an access level on the global variable gets the same response as for a key that no global
 * variable has. An access level that is too low is a refusal of the access control, which the endpoint does not catch,
 * so that the access-denied handler of the security chain answers it with the status code 403.
 */
@RestController
@Tag(name = "Global variable changes", description = "The delete of a global variable. A delete needs the access level"
		+ " delete on the global variable.")
class GlobalVariableEditController {

	private static final String KEY_PATH = ApiPath.PREFIX + "/global-variables/{key}";

	private final GlobalVariableService variables;

	GlobalVariableEditController(GlobalVariableService variables) {
		this.variables = variables;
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

}
