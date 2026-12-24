package io.opencelium.buildrules;

import java.util.Set;

import org.springframework.security.core.annotation.AuthenticationPrincipal;

/** Breaks the rule "only core.authz examines a role of the sender": Spring reads the roles for the endpoint. */
class PrincipalExpressionSample {

	boolean change(@AuthenticationPrincipal(expression = "roles") Set<String> roles) {
		return roles.contains("ADMIN");
	}

}
