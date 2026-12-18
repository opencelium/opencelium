/**
 * The OpenCelium users: their documents, the management by an admin, the first admin, the access rule of their icons,
 * and the short user list.
 * <p>
 * <b>API for other features:</b> this package holds only the API: the contracts of the services that the
 * authentication, the setup, the share, the invokers and the connectors use, the values of their operations and their
 * errors. The names {@code user::username-lookup} and {@code user::admin-lookup} open less of the feature.
 * <p>
 * <b>Endpoints</b>, 1 controller for each part that has endpoints:
 * <ul>
 * <li>{@code admin.UserAdminController}: the management of the OpenCelium users by an admin, {@code GET /api/users},
 * {@code POST /api/users}, {@code PATCH /api/users/{id}}, {@code POST /api/users/{id}/password-reset} and
 * {@code DELETE /api/users/{id}/totp}. Each endpoint needs the permission rule "tenant admin" with the stored
 * sender.</li>
 * <li>{@code directory.ShortUserListController}: the short user list, {@code GET /api/users/short-list}.</li>
 * </ul>
 * <b>Parts</b>, each with the entry class that the other parts use:
 * <ul>
 * <li>{@code store}, {@code ManagedUsers}: the user documents and their repository with its indexes, the
 * implementation of each contract of this package and of the stored sender of the access control, the password
 * encoder, the access rule of the icons of the OpenCelium users, and the read of an admin with the plain driver for the
 * setup wizard, which runs before Spring and gets the name {@code user::admin-lookup}. The entry class gives the admin
 * part the data of each OpenCelium user of the current tenant, as {@code ManagedUser}, makes a local OpenCelium user,
 * changes the email, the roles and the lock state of an OpenCelium user under the last admin rule, replaces the password
 * hash of a local OpenCelium user, and removes the TOTP data of an OpenCelium user. It gives the directory part the user
 * ID and the username of each OpenCelium user, as {@code NamedUser}, and nothing else of a user.</li>
 * <li>{@code admin}: no entry class for other parts. It gives the list, the make, the change, the reset of the password
 * and the reset of the TOTP data of the OpenCelium users to an admin: the rules of the username, the email and the
 * roles, the generated password and its hash, the icon fingerprint of each OpenCelium user from the icons feature, the
 * log line of each change, the end of the sessions of a locked OpenCelium user and of an OpenCelium user with a new
 * password through {@code UserSessions}, and the delete of the secrets of removed TOTP data through the secret provider,
 * with {@code ManagedUsers}.</li>
 * <li>{@code directory}: no entry class for other parts. It gives the short user list: the user ID, the username and
 * the icon fingerprint of each OpenCelium user of the current tenant, from {@code ManagedUsers} and from the icons
 * feature.</li>
 * </ul>
 * The annotation names each other feature that this one can use; the build fails on a use of any other. The
 * authentication uses this feature, so this feature never uses the authentication; it declares {@code UserSessions},
 * and the authentication implements it.
 */
@ApplicationModule(allowedDependencies = { "authz", "config", "config::mongo", "icon", "tenant" })
package io.opencelium.core.user;

import org.springframework.modulith.ApplicationModule;
