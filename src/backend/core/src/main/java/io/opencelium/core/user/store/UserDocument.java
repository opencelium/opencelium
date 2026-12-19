package io.opencelium.core.user.store;

import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

import javax.naming.InvalidNameException;
import javax.naming.ldap.LdapName;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import io.opencelium.common.secret.SecretReference;
import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.tenant.TenantDocument;
import io.opencelium.core.user.TotpBlock;
import io.opencelium.core.user.TotpState;
import io.opencelium.core.user.UserAccount;

/**
 * A user of one tenant, a tenant document; the username is unique per tenant, and so is the email
 * ({@link UserIndexes}). Holds the password hash in Spring Security's {@code {algorithm}hash} format, never the
 * password.
 *
 * @param email     the email of the user in lower case, or {@code null} when the user has none. The constructor
 *                  turns each email into lower case, so that each writer keeps it in the form that a login compares
 *                  without a difference between upper case and lower case.
 * @param locked    login refused
 * @param oidcLinks the accounts at an IdP that log in as this user; none for a user that logs in with a password
 *                  only. A pair of issuer and subject is the link of 1 user of the tenant ({@link UserIndexes}).
 * @param totp      the TOTP second factor of the user, or {@code null} when the user has no TOTP data
 * @param ldapLink  the account in the LDAP directory that logs in as this user, or {@code null} for a user that an
 *                  LDAP login did not make. The DN of the link is the link of 1 user of the tenant
 *                  ({@link UserIndexes}). The link keeps its DN in the form of {@link #standardDn}, so that each
 *                  writer keeps it in the form that a login compares.
 * @param emailSetByUser whether the user set its email itself, with the change of its own email; false when an admin,
 *                  an IdP or an LDAP directory gave the email. Nobody examined that the user owns such an email, so the
 *                  email link of an OIDC login does not trust it. Never {@code null}: the constructor turns a missing
 *                  value into false, so that a document from the time before the field reads as a document whose email
 *                  the user did not set itself.
 * @param deleteMark the user ID of the OpenCelium user whose delete of this user is running, or {@code null} while no
 *                  delete runs. A user with the mark counts as a deleted user for the stored sender, for the read of the
 *                  user by its ID and for a TOTP setup, and as a locked user for a login and for the last admin rule. A
 *                  delete that stops leaves the mark, so that the user stays locked until a second delete completes it.
 */
@Document(UserDocument.COLLECTION)
public record UserDocument(@Id String id, String tenantId, String username, String email, String passwordHash,
		Set<String> roles, boolean locked, Instant createdAt, List<OidcLink> oidcLinks, Totp totp, LdapLink ldapLink,
		Boolean emailSetByUser, String deleteMark) implements TenantDocument {

	/** The collection; {@link AdminLookup} reads it with the plain driver, and {@link UserRepository} queries it. */
	static final String COLLECTION = "users";

	static final String ID = "_id";

	static final String USERNAME = "username";

	static final String EMAIL = "email";

	static final String ROLES = "roles";

	static final String PASSWORD_HASH = "passwordHash";

	static final String LOCKED = "locked";

	static final String OIDC_LINKS = "oidcLinks";

	/** The field of the issuer in an OIDC link, below {@link #OIDC_LINKS}. */
	static final String OIDC_ISSUER = "issuer";

	/** The field of the subject in an OIDC link, below {@link #OIDC_LINKS}. */
	static final String OIDC_SUBJECT = "subject";

	static final String LDAP_LINK = "ldapLink";

	/** The field that marks an email that the user set itself. */
	static final String EMAIL_SET_BY_USER = "emailSetByUser";

	/** The field of the delete mark: the user ID of the OpenCelium user whose delete of this user is running. */
	static final String DELETE_MARK = "deleteMark";

	/** The field of the directory ID in the LDAP link, below {@link #LDAP_LINK}. */
	static final String LDAP_DIRECTORY_ID = "directoryId";

	/** The field of the DN in the LDAP link, below {@link #LDAP_LINK}. */
	static final String LDAP_DN = "dn";

	static final String TOTP = "totp";

	/** The field of the state in the TOTP data, below {@link #TOTP}. */
	static final String TOTP_STATE = "state";

	/** The field of the secret reference in the TOTP data, below {@link #TOTP}. */
	static final String TOTP_SECRET = "secret";

	/** The field of the unused recovery codes in the TOTP data, below {@link #TOTP}. */
	static final String TOTP_RECOVERY_CODES = "recoveryCodes";

	/** The field of the last accepted time step in the TOTP data, below {@link #TOTP}. */
	static final String TOTP_LAST_TIME_STEP = "lastTimeStep";

	/** The field of the TOTP block in the TOTP data, below {@link #TOTP}. */
	static final String TOTP_BLOCK = "block";

	/** The field of the wrong-code count in the TOTP block, below {@link #TOTP_BLOCK}. */
	static final String BLOCK_WRONG_CODES = "wrongCodes";

	/** The field of the end in the TOTP block, below {@link #TOTP_BLOCK}. */
	static final String BLOCK_END = "end";

	/**
	 * The field of the secret ID in a secret reference. Spring Data stores the field of an entity that is named
	 * {@code id} as {@code _id}, and its query mapper reads the name {@code id} in a path in the same way.
	 */
	static final String SECRET_ID = "id";

	public UserDocument {
		email = lowerCaseEmail(email);
		roles = roles == null ? Set.of() : Set.copyOf(roles);
		oidcLinks = oidcLinks == null ? List.of() : List.copyOf(oidcLinks);
		emailSetByUser = Boolean.TRUE.equals(emailSetByUser);
	}

	/** A user without an OIDC link. */
	public UserDocument(String id, String tenantId, String username, String email, String passwordHash,
			Set<String> roles, boolean locked, Instant createdAt) {
		this(id, tenantId, username, email, passwordHash, roles, locked, createdAt, List.of());
	}

	/** A user without TOTP data. */
	public UserDocument(String id, String tenantId, String username, String email, String passwordHash,
			Set<String> roles, boolean locked, Instant createdAt, List<OidcLink> oidcLinks) {
		this(id, tenantId, username, email, passwordHash, roles, locked, createdAt, oidcLinks, null);
	}

	/** A user without an LDAP link. */
	public UserDocument(String id, String tenantId, String username, String email, String passwordHash,
			Set<String> roles, boolean locked, Instant createdAt, List<OidcLink> oidcLinks, Totp totp) {
		this(id, tenantId, username, email, passwordHash, roles, locked, createdAt, oidcLinks, totp, null);
	}

	/** A user whose email an admin, an IdP or an LDAP directory gave, or that has no email. */
	public UserDocument(String id, String tenantId, String username, String email, String passwordHash,
			Set<String> roles, boolean locked, Instant createdAt, List<OidcLink> oidcLinks, Totp totp, LdapLink ldapLink) {
		this(id, tenantId, username, email, passwordHash, roles, locked, createdAt, oidcLinks, totp, ldapLink, false);
	}

	/** A user without a delete mark. */
	public UserDocument(String id, String tenantId, String username, String email, String passwordHash,
			Set<String> roles, boolean locked, Instant createdAt, List<OidcLink> oidcLinks, Totp totp, LdapLink ldapLink,
			Boolean emailSetByUser) {
		this(id, tenantId, username, email, passwordHash, roles, locked, createdAt, oidcLinks, totp, ldapLink,
				emailSetByUser, null);
	}

	/**
	 * Whether the user is a local OpenCelium user: it has a password in core, and no OIDC link. A user without a
	 * password is one that an OIDC login made or that an LDAP login keeps, so it logs in at an IdP or a directory.
	 */
	public boolean isLocal() {
		return passwordHash != null && oidcLinks.isEmpty();
	}

	/**
	 * Whether core alone keeps the credentials of the user: it has a password hash, and no OIDC link and no LDAP link.
	 * In contrast to {@link #isLocal()}, an LDAP link makes the user not local, also when it has a password hash. The
	 * conditional updates of {@link UserRepository} for the own account apply this condition, and 2 more: the user is not
	 * locked, and it still has the password hash that the caller compared.
	 */
	boolean isLocalWithoutLinks() {
		return passwordHash != null && oidcLinks.isEmpty() && ldapLink == null;
	}

	/** Whether the user confirmed a TOTP setup: false without TOTP data and during an unconfirmed setup. */
	public boolean isTotpOn() {
		return totp != null && totp.state() == TotpState.ON;
	}

	/**
	 * Whether the user starts no session: it is locked, or a delete of it is running or stopped, which the delete mark
	 * shows. The stored lock state stays the value of an admin.
	 */
	boolean isLoginRefused() {
		return locked || deleteMark != null;
	}

	/**
	 * The user as it is after the change: each field that the change writes has the new value, and each other field
	 * stays. A new email from the change is an email that the user did not set itself.
	 */
	UserDocument changedBy(UserChange change) {
		return new UserDocument(id, tenantId, username, change.changesEmail() ? change.email() : email, passwordHash,
				change.roles() != null ? change.roles() : roles, change.locked() != null ? change.locked() : locked,
				createdAt, oidcLinks, totp, ldapLink, change.changesEmail() ? Boolean.FALSE : emailSetByUser, deleteMark);
	}

	/**
	 * The part of the change that this user still holds: each field that the change names stays in the result only when
	 * the user has the value of the change in that field. A field that another write changed since is not in the result.
	 */
	UserChange stillHeldFrom(UserChange change) {
		boolean email = change.changesEmail() && Objects.equals(this.email, change.email());
		Set<String> heldRoles = change.roles() != null && change.roles().equals(roles) ? change.roles() : null;
		Boolean heldLocked = change.locked() != null && change.locked() == locked ? change.locked() : null;
		return new UserChange(email, email ? change.email() : null, heldRoles, heldLocked);
	}

	/** The user as the API of the users gives it to another feature. */
	UserAccount toAccount() {
		UserAccount.LdapLink link = ldapLink == null ? null : new UserAccount.LdapLink(ldapLink.directoryId(),
				ldapLink.dn());
		UserAccount.Totp accountTotp = totp == null ? null
				: new UserAccount.Totp(totp.state(), totp.secret(), totp.recoveryCodes());
		return new UserAccount(id, TenantId.of(tenantId), username, email, passwordHash, roles, isLoginRefused(), isLocal(),
				link, accountTotp);
	}

	/**
	 * The account of a person at an IdP: the claims {@code iss} and {@code sub} of its ID tokens.
	 *
	 * @param issuer  the issuer URL of the IdP
	 * @param subject the account of the person at the IdP
	 */
	public record OidcLink(String issuer, String subject) {

	}

	/**
	 * The account of a person in 1 LDAP directory of the installation.
	 *
	 * @param directoryId the ID of the LDAP configuration of the LDAP directory that holds the LDAP account
	 * @param dn          the DN of the LDAP account; the constructor turns it into the form of {@link #standardDn}
	 * @throws IllegalArgumentException when the DN is not a valid DN
	 */
	public record LdapLink(String directoryId, String dn) {

		public LdapLink {
			dn = standardDn(dn);
		}

		/** Without the DN: a DN names a person. */
		@Override
		public String toString() {
			return "LdapLink[directoryId=" + directoryId + ", dn=****]";
		}

	}

	/**
	 * The TOTP second factor of a user. It holds secret references, never a TOTP secret and never a recovery code.
	 *
	 * @param state         the state of the TOTP second factor
	 * @param secret        the secret reference of the TOTP secret, a secret of the tenant of the user
	 * @param recoveryCodes the secret references of the recovery codes that are still unused, each a secret of the
	 *                      tenant of the user; empty while the setup is not confirmed
	 * @param lastTimeStep  the time step of the newest TOTP code that core accepted, so that core accepts no TOTP
	 *                      code twice; {@code null} while the setup is not confirmed
	 * @param block         the count of the attempts since the last correct code and the end of the TOTP block of the
	 *                      user. A stored user without it has {@link TotpBlock#NONE}, and so does each constructor
	 *                      without it.
	 */
	public record Totp(TotpState state, SecretReference secret, List<SecretReference> recoveryCodes,
			Long lastTimeStep, TotpBlock block) {

		public Totp {
			recoveryCodes = recoveryCodes == null ? List.of() : List.copyOf(recoveryCodes);
			block = block == null ? TotpBlock.NONE : block;
		}

		/** TOTP data without a TOTP block: no wrong code yet. */
		public Totp(TotpState state, SecretReference secret, List<SecretReference> recoveryCodes, Long lastTimeStep) {
			this(state, secret, recoveryCodes, lastTimeStep, TotpBlock.NONE);
		}

		/** An unconfirmed TOTP setup: no recovery code and no accepted TOTP code yet. */
		public Totp(TotpState state, SecretReference secret) {
			this(state, secret, List.of(), null);
		}

	}

	/**
	 * The form in which core keeps and compares an email. {@link Locale#ROOT}, so that the default locale of the JVM
	 * does not change the letters, for example the {@code I} in Turkish.
	 */
	static String lowerCaseEmail(String email) {
		return email == null ? null : email.toLowerCase(Locale.ROOT);
	}

	/**
	 * The form in which core keeps and compares the DN of an LDAP link. The JDK parses the DN by the rules of LDAP and
	 * writes it again: without the spaces around {@code ,}, {@code =} and {@code +}, with each special character of a
	 * value escaped in 1 way, and in lower case with {@link Locale#ROOT}. Thus 2 texts of 1 DN that differ only in upper
	 * case and lower case, or in these spaces, give the same form. The naming attributes of an LDAP directory, for
	 * example {@code cn}, {@code ou}, {@code dc} and {@code uid}, compare their values without a difference between
	 * upper case and lower case, so an LDAP server accepts a bind with this form too.
	 *
	 * @throws IllegalArgumentException when the text is not a valid DN; the message does not repeat it, because a DN
	 *                                  names a person
	 */
	static String standardDn(String dn) {
		if (dn == null) {
			return null;
		}
		try {
			return new LdapName(new LdapName(dn).getRdns()).toString().toLowerCase(Locale.ROOT);
		}
		catch (InvalidNameException ex) {
			throw new IllegalArgumentException("The DN of an LDAP link is not a valid DN.");
		}
	}

	/** Without the password hash. */
	@Override
	public String toString() {
		return "UserDocument[id=" + id + ", tenant=" + tenantId + ", username=" + username + ", roles=" + roles
				+ ", locked=" + locked + "]";
	}

}
