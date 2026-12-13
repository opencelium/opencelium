/**
 * The OpenCelium users: their documents, the admin, and the access rule of their icons.
 * <p>
 * The annotation names each other feature that this one can use; the build fails on a use of any other. The
 * authentication uses this feature, so this feature never uses the authentication.
 */
@ApplicationModule(allowedDependencies = { "authz", "config", "config::mongo", "icon", "tenant" })
package io.opencelium.core.user;

import org.springframework.modulith.ApplicationModule;
