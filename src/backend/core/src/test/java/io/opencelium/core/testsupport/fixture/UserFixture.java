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
import io.opencelium.core.user.UserDocument;

/**
 * An OpenCelium user of the self-host tenant for a test of the login: a username and a password, and as options an
 * email, a lock, a generated password that the user must change, or an OIDC link. {@link #storeIn} stores the user
 * through the tenant runner and the tenant-document access, as core stores a user. The password hash has the format
 * of core, so the local login strategy compares the password with it. The user has no role. A user without a password
 * has no password hash, so no login of a test logs it in.
 */
public final class UserFixture {

	private static final PasswordEncoder PASSWORD_ENCODER = PasswordEncoderFactories.createDelegatingPasswordEncoder();

	private final String username;

	/** The password, or {@code null} for a user without a password. */
	private final String password;

	private String email;

	private boolean locked;

	private boolean generatedPassword;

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

	/** A user that cannot start a session. */
	public UserFixture locked() {
		this.locked = true;
		return this;
	}

	/** A password that core generated, issued now: the user must change it, and it is not old enough for a lock. */
	public UserFixture withAGeneratedPassword() {
		this.generatedPassword = true;
		return this;
	}

	/**
	 * An OIDC link to the account of a person at an IdP, as an OIDC login with the email-link option adds it to a user
	 * that has a password. The user keeps the password, so the local login strategy logs it in.
	 */
	public UserFixture withOidcLink(String issuer, String subject) {
		this.oidcLinks.add(new UserDocument.OidcLink(issuer, subject));
		return this;
	}

	/** @return the stored user, with the ID that the database gave it */
	public UserDocument storeIn(TenantRunner tenantRunner, TenantDocuments documents) {
		Instant now = Instant.now();
		String passwordHash = password == null ? null : PASSWORD_ENCODER.encode(password);
		Instant passwordIssuedAt = password == null ? null : now;
		var user = new UserDocument(null, TenantId.SELF_HOST.value(), username, email, passwordHash, Set.of(),
				generatedPassword, passwordIssuedAt, false, locked, now, oidcLinks);
		return TenantTasks.call(tenantRunner, TenantId.SELF_HOST, () -> documents.insert(user));
	}

}
