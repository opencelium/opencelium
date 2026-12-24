package io.opencelium.buildrules;

import org.springframework.security.config.annotation.web.builders.HttpSecurity;

/**
 * Breaks the rule "only core.authz examines a role of the sender": a security filter chain has a role check
 * for a path.
 */
class PathRoleSample {

	void secure(HttpSecurity http) {
		http.authorizeHttpRequests(requests -> requests.requestMatchers("/api/sample").hasRole("ADMIN"));
	}

}
