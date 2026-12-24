package io.opencelium.buildrules;

import org.springframework.security.access.prepost.PreAuthorize;

/** Breaks the rule "only core.authz examines a role": an endpoint has a role check of its own. */
class RoleAnnotationSample {

	@PreAuthorize("hasRole('ADMIN')")
	void change() {
	}

}
