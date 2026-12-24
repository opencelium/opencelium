package io.opencelium.buildrules;

import java.util.Collection;

import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.annotation.CurrentSecurityContext;

/** Breaks the rule "only core.authz examines a role of the sender": Spring reads the authorities for the endpoint. */
class ContextExpressionSample {

	boolean change(@CurrentSecurityContext(
			expression = "authentication.authorities") Collection<GrantedAuthority> authorities) {
		return !authorities.isEmpty();
	}

}
