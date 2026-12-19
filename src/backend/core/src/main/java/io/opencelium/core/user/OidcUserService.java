package io.opencelium.core.user;

import io.opencelium.core.tenant.NoCurrentTenantException;

/**
 * Finds or creates the user of an OIDC login in the current tenant. It refuses a locked user, and a new user whose
 * verified email belongs to another user. Each operation stops with {@link NoCurrentTenantException} without a current
 * tenant.
 */
public interface OidcUserService {

	/**
	 * The OpenCelium user of the correct ID token of an OIDC login, in the current tenant, for an OIDC provider without
	 * the email-link option:
	 * <ol>
	 * <li>The user with the OIDC link of the issuer and the subject of the ID token.</li>
	 * <li>Else a new user with that OIDC link: it has the role {@code MEMBER} and no password, so only the OIDC login of
	 * the link logs it in. Its username is the verified email of the ID token, else the provider ID and the subject,
	 * with a number after it when another user has that username. It gets the email of the ID token only when the IdP
	 * verified it.</li>
	 * </ol>
	 * The unique index of the OIDC link refuses a second user for the link, so of 2 logins of the same account that
	 * make a user at the same time, both get the user that was stored first. A user that the lookup finds must not be
	 * locked. Core changes no user when it refuses.
	 *
	 * @param providerId the provider ID of the OIDC provider of the login, for the username
	 * @param identity   the claims of the checked ID token
	 * @throws UserLockedException   when the user with the OIDC link is locked
	 * @throws EmailTakenException   when the new user needs the verified email of the ID token and another user has it,
	 *                               compared without a difference between upper case and lower case
	 * @throws IllegalStateException when the logins that run at the same time change the users on each attempt, so that
	 *                               the lookup finds no user and makes none
	 */
	UserAccount findOrCreateByOidcLink(String providerId, OidcIdentity identity);

	/**
	 * The OpenCelium user of the correct ID token of an OIDC login, in the current tenant, for an OIDC provider with the
	 * email-link option. The rules are those of {@link #findOrCreateByOidcLink}, with this rule between them: when the
	 * IdP verified the email of the ID token, the user with that email, compared without a difference between upper case
	 * and lower case, is the user of the login. It gets the OIDC link, so that the next login of the account finds it by
	 * the link, and a link that it has already stays. Its roles stay as they are, and a user with the role ADMIN is such
	 * a user too. An email that the user set itself, with the change of its own email, gives no user: nobody examined
	 * that the user owns it. The new user then needs the email of another user, so the lookup refuses the login.
	 * <p>
	 * The link is added by 1 conditional update, so that a user locked after the lookup, with another email after the
	 * lookup, or with an email that it set itself after the lookup, does not get it.
	 *
	 * @param providerId the provider ID of the OIDC provider of the login, for the username
	 * @param identity   the claims of the checked ID token
	 * @throws UserLockedException   when the user with the OIDC link, or the user with the email from an admin, an IdP
	 *                               or an LDAP directory, is locked
	 * @throws EmailTakenException   when the user with the verified email of the ID token set that email itself, or when
	 *                               the new user needs the email and another user has it
	 * @throws IllegalStateException when the logins that run at the same time change the users on each attempt, so that
	 *                               the lookup finds no user and makes none
	 */
	UserAccount findOrCreateByOidcLinkOrEmail(String providerId, OidcIdentity identity);

	/**
	 * The OpenCelium user of the correct ID token of an OIDC login, in the current tenant, for an OIDC provider with
	 * role mapping and without the email-link option. The lookup and the refusals are those of
	 * {@link #findOrCreateByOidcLink(String, OidcIdentity)}, and the roles follow the rules of
	 * {@link LdapUserService#findOrCreateByLdapLink(LdapIdentity, MappedRoles)}: a new user gets the mapped roles, a
	 * user without a password gets them instead of its roles, a user with a password keeps its roles, and the last
	 * admin rule and the log lines apply.
	 *
	 * @param providerId the provider ID of the OIDC provider of the login, for the username
	 * @param identity   the claims of the checked ID token
	 * @param roles      the roles of the person from the role mapping of the OIDC provider
	 * @return the OpenCelium user with the roles that it has after the operation
	 * @throws UserLockedException   when the user with the OIDC link is locked
	 * @throws EmailTakenException   as in {@link #findOrCreateByOidcLink(String, OidcIdentity)}
	 * @throws IllegalStateException as in {@link #findOrCreateByOidcLink(String, OidcIdentity)}
	 */
	UserAccount findOrCreateByOidcLink(String providerId, OidcIdentity identity, MappedRoles roles);

	/**
	 * The OpenCelium user of the correct ID token of an OIDC login, in the current tenant, for an OIDC provider with
	 * role mapping and with the email-link option. The lookup and the refusals are those of
	 * {@link #findOrCreateByOidcLinkOrEmail(String, OidcIdentity)}, and the roles follow the rules of
	 * {@link #findOrCreateByOidcLink(String, OidcIdentity, MappedRoles)}, also for a user that gets the OIDC link by its
	 * email.
	 *
	 * @param providerId the provider ID of the OIDC provider of the login, for the username
	 * @param identity   the claims of the checked ID token
	 * @param roles      the roles of the person from the role mapping of the OIDC provider
	 * @return the OpenCelium user with the roles that it has after the operation
	 * @throws UserLockedException   when the user with the OIDC link, or the user with the email, is locked
	 * @throws EmailTakenException   as in {@link #findOrCreateByOidcLinkOrEmail(String, OidcIdentity)}
	 * @throws IllegalStateException as in {@link #findOrCreateByOidcLinkOrEmail(String, OidcIdentity)}
	 */
	UserAccount findOrCreateByOidcLinkOrEmail(String providerId, OidcIdentity identity, MappedRoles roles);

}
