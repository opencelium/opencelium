package io.opencelium.buildrules;

import io.opencelium.core.auth.UserPrincipal;

/**
 * Breaks the rule "only core.authz examines a role of the sender": a feature reads the roles of the
 * sender from the principal.
 */
class PrincipalRolesSample {

	boolean isAdmin(UserPrincipal principal) {
		return principal.roles().contains("ADMIN");
	}

}
