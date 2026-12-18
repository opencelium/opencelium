/**
 * The OpenCelium users: their documents, the admin, and the access rule of their icons.
 * <p>
 * <b>API for other features:</b> this package holds only the API: the contracts of the services that the
 * authentication, the setup, the share, the invokers and the connectors use, the values of their operations and their
 * errors. The names {@code user::username-lookup} and {@code user::admin-lookup} open less of the feature.
 * <p>
 * <b>Parts</b>:
 * <ul>
 * <li>{@code store}: the user documents and their repository with its indexes, the implementation of each contract of
 * this package, the password encoder, the access rule of the icons of the OpenCelium users, and the read of an admin
 * with the plain driver for the setup wizard, which runs before Spring and gets the name {@code user::admin-lookup}.
 * </li>
 * </ul>
 * The annotation names each other feature that this one can use; the build fails on a use of any other. The
 * authentication uses this feature, so this feature never uses the authentication.
 */
@ApplicationModule(allowedDependencies = { "authz", "config", "config::mongo", "icon", "tenant" })
package io.opencelium.core.user;

import org.springframework.modulith.ApplicationModule;
