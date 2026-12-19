package io.opencelium.core.user;

import io.opencelium.core.tenant.NoCurrentTenantException;

/**
 * Finds or creates the user of an LDAP login in the current tenant. It refuses a locked user, and a new user whose
 * username or email belongs to another user. Each operation stops with {@link NoCurrentTenantException} without a
 * current tenant.
 */
public interface LdapUserService {

	/**
	 * The OpenCelium user of the LDAP account of a correct LDAP login, in the current tenant:
	 * <ol>
	 * <li>The user with the LDAP link of the DN. A DN that differs only in upper case and lower case, or in the spaces
	 * around the separators, is the same DN. The user keeps its username and its
	 * email, also when the LDAP account has other values now.</li>
	 * <li>Else a new user with that LDAP link: it has the role {@code MEMBER} and no password, and it is not locked, so
	 * only the LDAP login of the link logs it in. It gets the username and the email of the LDAP account, the email in
	 * lower case, or no email when the LDAP account has none.</li>
	 * </ol>
	 * The unique index of the LDAP link refuses a second user for the link, so of 2 logins of the same LDAP account that
	 * make a user at the same time, both get the user that was stored first. A user that the lookup finds must not be
	 * locked. A new user must not take the username or the email of another user, so that they stay with their owner;
	 * when both are taken, the refusal is that of the username. Core makes no user and changes no user when it refuses.
	 *
	 * @param identity the LDAP account of the login
	 * @return the OpenCelium user, as the login starts its session
	 * @throws UserLockedException      when the user with the LDAP link is locked
	 * @throws UsernameTakenException   when the new user needs the username of the LDAP account and another user has it,
	 *                                  compared exactly, or has it as its email, compared without a difference between
	 *                                  upper case and lower case
	 * @throws EmailTakenException      when the new user needs the email of the LDAP account and another user has it,
	 *                                  compared without a difference between upper case and lower case
	 * @throws IllegalArgumentException when the DN of the LDAP account is not a valid DN
	 * @throws IllegalStateException    when the logins that run at the same time change the users on each attempt, so
	 *                                  that the lookup finds no user and makes none
	 */
	LdapUser findOrCreateByLdapLink(LdapIdentity identity);

	/**
	 * The OpenCelium user of the LDAP account of a correct LDAP login, in the current tenant, for an LDAP configuration
	 * with role mapping. The lookup and the refusals are those of {@link #findOrCreateByLdapLink(LdapIdentity)}, with
	 * these differences in the roles:
	 * <ul>
	 * <li>A new user gets the roles of the role mapping and not only {@code MEMBER}.</li>
	 * <li>A user that exists, and has no password, gets the roles of the role mapping instead of the roles that it
	 * had: the roles that the role mapping does not give are removed. A user with a password keeps its roles.</li>
	 * </ul>
	 * The last admin rule applies: when the roles would take {@code ADMIN} from the last unlocked user with that role of
	 * the tenant, that user keeps its roles, and the user that the operation gives has them. The store writes 1 log
	 * line with the user ID and the new roles when it changes the roles, and 1 warning with the user ID when the person
	 * has no group, or when the last admin rule keeps the roles. No line holds a group.
	 *
	 * @param identity the LDAP account of the login
	 * @param roles    the roles of the person from the role mapping of the LDAP configuration
	 * @return the OpenCelium user with the roles that it has after the operation, as the login starts its session
	 * @throws UserLockedException      when the user with the LDAP link is locked
	 * @throws UsernameTakenException   as in {@link #findOrCreateByLdapLink(LdapIdentity)}
	 * @throws EmailTakenException      as in {@link #findOrCreateByLdapLink(LdapIdentity)}
	 * @throws IllegalArgumentException when the DN of the LDAP account is not a valid DN
	 * @throws IllegalStateException    as in {@link #findOrCreateByLdapLink(LdapIdentity)}
	 */
	LdapUser findOrCreateByLdapLink(LdapIdentity identity, MappedRoles roles);

}
