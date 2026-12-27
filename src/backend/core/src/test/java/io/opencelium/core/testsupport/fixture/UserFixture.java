package io.opencelium.core.testsupport.fixture;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.TenantTasks;
import io.opencelium.core.user.store.UserDocument;

/**
 * An OpenCelium user of the self-host tenant for a test of the login: a username and a password, and as options an
 * email, roles, a lock, an OIDC link or another tenant. {@link #storeIn} stores the user through the tenant runner and the
 * tenant-document access, as core stores a user. The password hash has the format of core, so the local login strategy
 * compares the password with it. The user has no role, unless the test gives it roles. A user without a password has
 * no password hash, so no login of a test logs it in.
 */
public final class UserFixture {

	private static final PasswordEncoder PASSWORD_ENCODER = PasswordEncoderFactories.createDelegatingPasswordEncoder();

	private final String username;

	/** The password, or {@code null} for a user without a password. */
	private final String password;

	private String email;

	private boolean locked;

	private Set<String> roles = Set.of();

	private TenantId tenant = TenantId.SELF_HOST;

	private final List<UserDocument.OidcLink> oidcLinks = new ArrayList<>();

	private UserFixture(String username, String password) {
		this.username = username;
		this.password = password;
	}

	/** A user that is not locked, with no email and with a password that the user chose. */
	public static UserFixture aUser(String username, String password) {
		return new UserFixture(username, password);
	}

	/**
	 * A user that is not locked, with no email and with no password in core: the form of an LDAP OpenCelium user and
	 * of a user that an OIDC login made.
	 */
	public static UserFixture aUserWithoutPassword(String username) {
		return new UserFixture(username, null);
	}

	/** The email as the test gives it; the user document decides how core keeps it. */
	public UserFixture withEmail(String email) {
		this.email = email;
		return this;
	}

	/** The roles of the user, for example {@code Roles.MEMBER}; they replace the roles of an earlier call. */
	public UserFixture withRoles(String... roles) {
		this.roles = Set.of(roles);
		return this;
	}

	/** A user of this tenant in place of the self-host tenant, for a test in the cloud mode. */
	public UserFixture ofTenant(TenantId tenant) {
		this.tenant = tenant;
		return this;
	}

	/** A user that cannot start a session. */
	public UserFixture locked() {
		this.locked = true;
		return this;
	}

	/**
	 * An OIDC link to the account of a person at an IdP, as an OIDC login with the email-link option adds it to a user
	 * that has a password. The user keeps the password hash, but the local login strategy does not log it in: the user
	 * logs in only through an OIDC provider.
	 */
	public UserFixture withOidcLink(String issuer, String subject) {
		this.oidcLinks.add(new UserDocument.OidcLink(issuer, subject));
		return this;
	}

	/** @return the stored user, with the ID that the database gave it */
	public UserDocument storeIn(TenantRunner tenantRunner, TenantDocuments documents) {
		Instant now = Instant.now();
		String passwordHash = password == null ? null : PASSWORD_ENCODER.encode(password);
		var user = new UserDocument(null, tenant.value(), username, email, passwordHash, roles, locked, now, oidcLinks);
		return TenantTasks.call(tenantRunner, tenant, () -> documents.insert(user));
	}

}
