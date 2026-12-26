/**
 * Authentication: the login strategies, the sessions with their tokens, and the security filter chains.
 * <p>
 * This package holds what another feature and each part of the authentication can use: the user of a request, the
 * error responses, the declaration of an open endpoint and of an upload, the size limit of a request body, and the
 * line that lets core handle only 1 or a few requests at the same time for each user. Each part is in a sub-package,
 * and this package uses none of them. The sub-package {@code shared} holds what only the login strategies use: the places
 * of the logins that wait for an external login server.
 * <p>
 * The annotation names each other feature that this one can use; the build fails on a use of any other. Of the keys,
 * this feature gets only the token signature.
 */
@ApplicationModule(allowedDependencies = { "authz", "config", "icon", "secrets", "secrets::token-signature",
		"settings", "tenant", "user" })
package io.opencelium.core.auth;

import org.springframework.modulith.ApplicationModule;
