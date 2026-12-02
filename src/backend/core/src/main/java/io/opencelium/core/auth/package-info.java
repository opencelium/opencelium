/**
 * Authentication: the login strategies, the sessions with their tokens, and the security filter chains.
 * <p>
 * The annotation names each other feature that this one can use; the build fails on a use of any other. Of the keys,
 * this feature gets only the token signature.
 */
@ApplicationModule(allowedDependencies = { "authz", "config", "secrets", "secrets::token-signature", "settings",
		"tenant", "user" })
package io.opencelium.core.auth;

import org.springframework.modulith.ApplicationModule;
