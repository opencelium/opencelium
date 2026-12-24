package io.opencelium.buildrules;

import org.springframework.security.core.Authentication;

/** Breaks the rule "only core.authz examines a role of the sender": a feature reads the authorities of the login. */
class AuthoritiesSample {

	boolean hasAnAuthority(Authentication authentication) {
		return !authentication.getAuthorities().isEmpty();
	}

}
