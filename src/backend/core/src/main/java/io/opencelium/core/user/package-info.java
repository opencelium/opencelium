/**
 * The OpenCelium users: their documents, the admin, the access rule of their icons, and the short user list.
 * <p>
 * <b>API for other features:</b> this package holds only the API: the contracts of the services that the
 * authentication, the setup, the share, the invokers and the connectors use, the values of their operations and their
 * errors. The names {@code user::username-lookup} and {@code user::admin-lookup} open less of the feature.
 * <p>
 * <b>Endpoints</b>, 1 controller for each part that has endpoints:
 * <ul>
 * <li>{@code directory.ShortUserListController}: the short user list, {@code GET /api/users/short-list}.</li>
 * </ul>
 * <b>Parts</b>, each with the entry class that the other parts use:
 * <ul>
 * <li>{@code store}, {@code UsernameReader}: the user documents and their repository with its indexes, the
 * implementation of each contract of this package, the password encoder, the access rule of the icons of the OpenCelium
 * users, and the read of an admin with the plain driver for the setup wizard, which runs before Spring and gets the
 * name {@code user::admin-lookup}. The entry class gives the other parts the user ID and the username of each
 * OpenCelium user of the current tenant, as {@code NamedUser}, and nothing else of a user.</li>
 * <li>{@code directory}: no entry class for other parts. It gives the short user list: the user ID, the username and
 * the icon fingerprint of each OpenCelium user of the current tenant, from {@code UsernameReader} and from the icons
 * feature.</li>
 * </ul>
 * The annotation names each other feature that this one can use; the build fails on a use of any other. The
 * authentication uses this feature, so this feature never uses the authentication.
 */
@ApplicationModule(allowedDependencies = { "authz", "config", "config::mongo", "icon", "tenant" })
package io.opencelium.core.user;

import org.springframework.modulith.ApplicationModule;
