package io.opencelium.buildrules;

import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.access.expression.WebExpressionAuthorizationManager;

/** Breaks the rule "only core.authz examines a role of the sender": the role check of a path is an expression. */
class PathExpressionSample {

	void secure(HttpSecurity http) {
		http.authorizeHttpRequests(requests -> requests.requestMatchers("/api/sample")
			.access(new WebExpressionAuthorizationManager("hasRole('ADMIN')")));
	}

}
