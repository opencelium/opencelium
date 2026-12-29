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

@Document(UserDocument.COLLECTION)
public record UserDocument(@Id String id, String tenantId, String username, String email, String passwordHash,
		Set<String> roles, boolean locked, Instant createdAt, List<OidcLink> oidcLinks, Totp totp, LdapLink ldapLink,
		Boolean emailSetByUser, String deleteMark) implements TenantDocument {

	static final String COLLECTION = "users";

	static final String ID = "_id";

	static final String USERNAME = "username";

	static final String EMAIL = "email";

	static final String ROLES = "roles";

	static final String PASSWORD_HASH = "passwordHash";

	static final String LOCKED = "locked";

	static final String OIDC_LINKS = "oidcLinks";

	static final String OIDC_ISSUER = "issuer";

	static final String OIDC_SUBJECT = "subject";

	static final String LDAP_LINK = "ldapLink";

	static final String EMAIL_SET_BY_USER = "emailSetByUser";

	static final String DELETE_MARK = "deleteMark";

	static final String LDAP_DIRECTORY_ID = "directoryId";

	static final String LDAP_DN = "dn";

	static final String TOTP = "totp";

	static final String TOTP_STATE = "state";

	static final String TOTP_SECRET = "secret";

	static final String TOTP_RECOVERY_CODES = "recoveryCodes";

	static final String TOTP_LAST_TIME_STEP = "lastTimeStep";

	static final String TOTP_BLOCK = "block";

	static final String BLOCK_WRONG_CODES = "wrongCodes";

	static final String BLOCK_END = "end";

	/**
	 * Spring Data stores a field with the name {@code id} as {@code _id}, and its query mapper changes the name in a
	 * path too.
	 */
	static final String SECRET_ID = "id";

	public UserDocument {
		email = lowerCaseEmail(email);
		roles = roles == null ? Set.of() : Set.copyOf(roles);
		oidcLinks = oidcLinks == null ? List.of() : List.copyOf(oidcLinks);
		// Spring Data gives null for a field that a stored document does not have, so this is no boolean.
		emailSetByUser = Boolean.TRUE.equals(emailSetByUser);
	}

	public UserDocument(String id, String tenantId, String username, String email, String passwordHash,
			Set<String> roles, boolean locked, Instant createdAt) {
		this(id, tenantId, username, email, passwordHash, roles, locked, createdAt, List.of());
	}

	public UserDocument(String id, String tenantId, String username, String email, String passwordHash,
			Set<String> roles, boolean locked, Instant createdAt, List<OidcLink> oidcLinks) {
		this(id, tenantId, username, email, passwordHash, roles, locked, createdAt, oidcLinks, null);
	}

	public UserDocument(String id, String tenantId, String username, String email, String passwordHash,
			Set<String> roles, boolean locked, Instant createdAt, List<OidcLink> oidcLinks, Totp totp) {
		this(id, tenantId, username, email, passwordHash, roles, locked, createdAt, oidcLinks, totp, null);
	}

	public UserDocument(String id, String tenantId, String username, String email, String passwordHash,
			Set<String> roles, boolean locked, Instant createdAt, List<OidcLink> oidcLinks, Totp totp, LdapLink ldapLink) {
		this(id, tenantId, username, email, passwordHash, roles, locked, createdAt, oidcLinks, totp, ldapLink, false);
	}

	public UserDocument(String id, String tenantId, String username, String email, String passwordHash,
			Set<String> roles, boolean locked, Instant createdAt, List<OidcLink> oidcLinks, Totp totp, LdapLink ldapLink,
			Boolean emailSetByUser) {
		this(id, tenantId, username, email, passwordHash, roles, locked, createdAt, oidcLinks, totp, ldapLink,
				emailSetByUser, null);
	}

	/**
	 * True also with an LDAP link. {@code UserRepository.startTotpSetupIfUnchanged} repeats this condition in the
	 * database: change both.
	 */
	public boolean isLocal() {
		return passwordHash != null && oidcLinks.isEmpty();
	}

	/** {@code UserRepository.localUser} repeats this condition in the database: change both. */
	boolean isLocalWithoutLinks() {
		return passwordHash != null && oidcLinks.isEmpty() && ldapLink == null;
	}

	public boolean isTotpOn() {
		return totp != null && totp.state() == TotpState.ON;
	}

	boolean isLoginRefused() {
		return locked || deleteMark != null;
	}

	UserDocument changedBy(UserChange change) {
		return new UserDocument(id, tenantId, username, change.changesEmail() ? change.email() : email, passwordHash,
				change.roles() != null ? change.roles() : roles, change.locked() != null ? change.locked() : locked,
				createdAt, oidcLinks, totp, ldapLink, change.changesEmail() ? Boolean.FALSE : emailSetByUser, deleteMark);
	}

	UserChange stillHeldFrom(UserChange change) {
		boolean email = change.changesEmail() && Objects.equals(this.email, change.email());
		Set<String> heldRoles = change.roles() != null && change.roles().equals(roles) ? change.roles() : null;
		Boolean heldLocked = change.locked() != null && change.locked() == locked ? change.locked() : null;
		return new UserChange(email, email ? change.email() : null, heldRoles, heldLocked);
	}

	UserAccount toAccount() {
		UserAccount.LdapLink link = ldapLink == null ? null : new UserAccount.LdapLink(ldapLink.directoryId(),
				ldapLink.dn());
		UserAccount.Totp accountTotp = totp == null ? null
				: new UserAccount.Totp(totp.state(), totp.secret(), totp.recoveryCodes());
		return new UserAccount(id, TenantId.of(tenantId), username, email, passwordHash, roles, isLoginRefused(), isLocal(),
				link, accountTotp);
	}

	public record OidcLink(String issuer, String subject) {

	}

	public record LdapLink(String directoryId, String dn) {

		public LdapLink {
			dn = standardDn(dn);
		}

		@Override
		public String toString() {
			return "LdapLink[directoryId=" + directoryId + ", dn=****]";
		}

	}

	public record Totp(TotpState state, SecretReference secret, List<SecretReference> recoveryCodes,
			Long lastTimeStep, TotpBlock block) {

		public Totp {
			recoveryCodes = recoveryCodes == null ? List.of() : List.copyOf(recoveryCodes);
			block = block == null ? TotpBlock.NONE : block;
		}

		public Totp(TotpState state, SecretReference secret, List<SecretReference> recoveryCodes, Long lastTimeStep) {
			this(state, secret, recoveryCodes, lastTimeStep, TotpBlock.NONE);
		}

		public Totp(TotpState state, SecretReference secret) {
			this(state, secret, List.of(), null);
		}

	}

	/** {@link Locale#ROOT}: with the locale of a Turkish system, {@code I} becomes another letter. */
	static String lowerCaseEmail(String email) {
		return email == null ? null : email.toLowerCase(Locale.ROOT);
	}

	/**
	 * A change of this form makes the stored LDAP links unfindable, and the login of a linked user binds with it.
	 * {@link LdapName} gives back the text that it got, so only a name from the parts loses the spaces. The exception
	 * has no DN and no cause, because a DN names a person.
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

	@Override
	public String toString() {
		// Without the password hash and the email: a log line can show this text.
		return "UserDocument[id=" + id + ", tenant=" + tenantId + ", username=" + username + ", roles=" + roles
				+ ", locked=" + locked + "]";
	}

}
