/**
 * The OpenCelium users: their documents, the management by an admin, the first admin, the access rule of their icons,
 * and the short user list.
 * <p>
 * <b>API for other features:</b> this package holds only the API: the contracts of the services that the
 * authentication, the setup, the share, the invokers and the connectors use, the values of their operations and their
 * errors. The names {@code user::username-lookup} and {@code user::admin-lookup} open less of the feature. The name
 * {@code user::owned-resources} opens {@code OwnedResources}, the contract that a feature with resources that have an
 * owner implements, to give the resources of a deleted OpenCelium user to a new owner.
 * <p>
 * <b>Endpoints</b>, 1 controller for each part that has endpoints:
 * <ul>
 * <li>{@code admin.UserAdminController}: the management of the OpenCelium users by an admin, {@code GET /api/users},
 * {@code POST /api/users}, {@code PATCH /api/users/{id}}, {@code POST /api/users/{id}/password-reset},
 * {@code DELETE /api/users/{id}/totp} and {@code DELETE /api/users/{id}}. Each endpoint needs the permission rule
 * "tenant admin" with the stored sender.</li>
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
 * hash of a local OpenCelium user, removes the TOTP data of an OpenCelium user, puts, takes over and removes the delete
 * mark and deletes the user document. It gives the directory part the user ID and the username of each OpenCelium user, as
 * {@code NamedUser}, and nothing else of a user.</li>
 * <li>{@code admin}: no entry class for other parts. It gives the list, the make, the change, the reset of the password
 * and the reset of the TOTP data of the OpenCelium users to an admin: the rules of the username, the email and the
 * roles, the generated password and its hash, the icon fingerprint of each OpenCelium user from the icons feature, the
 * log line of each change, the end of the sessions of a locked OpenCelium user and of an OpenCelium user with a new
 * password through {@code UserSessions}, and the delete of the secrets of removed TOTP data through the secret provider,
 * with {@code ManagedUsers}. It also gives the delete of an OpenCelium user, in {@code UserDeleteService}: the delete
 * mark, the second ask of the permission rule, the take-over of the mark, the end of the sessions, the removal of the
 * TOTP data, the delete of the icon, the move of the resources through each implementation of {@code OwnedResources},
 * and the delete of the user document last, so that a delete that stops leaves the user document with its mark.</li>
 * <li>{@code directory}: no entry class for other parts. It gives the short user list: the user ID, the username and
 * the icon fingerprint of each OpenCelium user of the current tenant, from {@code ManagedUsers} and from the icons
 * feature.</li>
 * </ul>
 * The annotation names each other feature that this one can use; the build fails on a use of any other. The
 * authentication uses this feature, so this feature never uses the authentication; it declares {@code UserSessions}
 * and {@code RoleMappingLinks}, and the authentication implements them.
 * <p>
 * <b>The roles of a login:</b> an LDAP login and an OIDC login with role mapping give {@code MappedRoles}, the roles
 * that the login strategy calculated from the groups of the person, to the operations of {@code LdapUserService} and
 * {@code OidcUserService}. No group reaches this feature. The store sets the roles of the OpenCelium user without a
 * password, applies the last admin rule, and writes the log line. An admin cannot change the roles of such an
 * OpenCelium user while its link has role mapping, which {@code RoleMappingLinks} tells.
 * <p>
 * <b>The own account:</b> an OpenCelium user changes its own password and its own email with 2 operations of
 * {@code UserService}, {@code changeOwnPassword} and {@code changeOwnEmail}. The owner of the user document does the
 * checks and the write: the user exists, it keeps its password in core only (a password hash, no link to an LDAP
 * directory or to an IdP), it is not locked, the current password is its password, and for an email, no other user
 * has it as its email or as its username. The write is 1 conditional update that applies only to a user that is still
 * local, and it writes only the password hash or only the email in lower case. The new password follows
 * {@code PasswordRules}, and the new email has the form of {@code EmailForm}; the caller examines both first. The
 * endpoints are in the part {@code account} of the authentication, because the end of the other sessions after a new
 * password keeps the session of the request, which only the principal of the authentication names: the service there
 * ends the sessions through {@code UserSessions.endAllExcept}.
 */
@ApplicationModule(allowedDependencies = { "authz", "config", "config::mongo", "icon", "tenant" })
package io.opencelium.core.user;

import org.springframework.modulith.ApplicationModule;
