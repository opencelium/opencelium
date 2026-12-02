package io.opencelium.core.user;

import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import io.opencelium.common.secret.SecretReference;
import io.opencelium.core.tenant.TenantDocument;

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
 *                  ({@link UserIndexes}).
 */
@Document(UserDocument.COLLECTION)
public record UserDocument(@Id String id, String tenantId, String username, String email, String passwordHash,
		Set<String> roles, boolean locked, Instant createdAt, List<OidcLink> oidcLinks, Totp totp, LdapLink ldapLink)
		implements TenantDocument {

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

	/**
	 * Whether the user is a local OpenCelium user: it has a password in core, and no OIDC link. A user without a
	 * password is one that an OIDC login made or that an LDAP login keeps, so it logs in at an IdP or a directory.
	 */
	public boolean isLocal() {
		return passwordHash != null && oidcLinks.isEmpty();
	}

	/** Whether the user confirmed a TOTP setup: false without TOTP data and during an unconfirmed setup. */
	public boolean isTotpOn() {
		return totp != null && totp.state() == TotpState.ON;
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
	 * The account of a person in the LDAP directory.
	 *
	 * @param dn the DN of the LDAP account
	 */
	public record LdapLink(String dn) {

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

	/** The states of the TOTP second factor of a user. */
	public enum TotpState {

		/** A TOTP setup started with a new TOTP secret, and the user did not confirm it. */
		SETUP,

		/** The user confirmed the TOTP setup with a TOTP code, so each login needs a TOTP code or a recovery code. */
		ON

	}

	/**
	 * The form in which core keeps and compares an email. {@link Locale#ROOT}, so that the default locale of the JVM
	 * does not change the letters, for example the {@code I} in Turkish.
	 */
	static String lowerCaseEmail(String email) {
		return email == null ? null : email.toLowerCase(Locale.ROOT);
	}

	/** Without the password hash. */
	@Override
	public String toString() {
		return "UserDocument[id=" + id + ", tenant=" + tenantId + ", username=" + username + ", roles=" + roles
				+ ", locked=" + locked + "]";
	}

}
