package io.opencelium.buildrules;

import org.springframework.web.context.request.WebRequest;

/** Breaks the rule "only core.authz examines a role of the sender": an endpoint asks the web request for a role. */
class WebRequestRoleSample {

	boolean isAdmin(WebRequest request) {
		return request.isUserInRole("ADMIN");
	}

}
