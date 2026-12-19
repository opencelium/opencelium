package io.opencelium.core.user.store;

import java.time.Clock;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import io.opencelium.core.tenant.CurrentTenant;
import io.opencelium.core.user.EmailTakenException;
import io.opencelium.core.user.MappedRoles;
import io.opencelium.core.user.OidcIdentity;
import io.opencelium.core.user.OidcUserService;
import io.opencelium.core.user.UserAccount;
import io.opencelium.core.user.UserLockedException;

/**
 * The {@link OidcUserService} of the user documents. Without role mapping, a new user gets the role {@code MEMBER}, and
 * the lookup of a user that exists, also the add of an OIDC link to it, keeps its roles. With role mapping,
 * {@link LoginRoles} sets the roles of the user. A lookup that an index refuses, because another login changed the
 * users after the read, reads the users again, at most a fixed number of times.
 */
@Service
class StoredOidcUserService implements OidcUserService {

	/**
	 * How often the lookup reads the users again when another login changed them after the read, for example it took
	 * the username.
	 */
	private static final int OIDC_USER_ATTEMPTS = 3;

	private final UserRepository users;

	private final CurrentTenant currentTenant;

	private final Clock clock;

	private final LoginRoles loginRoles;

	StoredOidcUserService(UserRepository users, CurrentTenant currentTenant, Clock clock, LoginRoles loginRoles) {
		this.users = users;
		this.currentTenant = currentTenant;
		this.clock = clock;
		this.loginRoles = loginRoles;
	}

	@Override
	public UserAccount findOrCreateByOidcLink(String providerId, OidcIdentity identity) {
		return findOrCreateByOidc(providerId, identity, false, null);
	}

	@Override
	public UserAccount findOrCreateByOidcLinkOrEmail(String providerId, OidcIdentity identity) {
		return findOrCreateByOidc(providerId, identity, true, null);
	}

	@Override
	public UserAccount findOrCreateByOidcLink(String providerId, OidcIdentity identity, MappedRoles roles) {
		Objects.requireNonNull(roles, "roles");
		return findOrCreateByOidc(providerId, identity, false, roles);
	}

	@Override
	public UserAccount findOrCreateByOidcLinkOrEmail(String providerId, OidcIdentity identity, MappedRoles roles) {
		Objects.requireNonNull(roles, "roles");
		return findOrCreateByOidc(providerId, identity, true, roles);
	}

	/** @param roles the roles of the role mapping, or {@code null} for a login without role mapping */
	private UserAccount findOrCreateByOidc(String providerId, OidcIdentity identity, boolean emailLink,
			MappedRoles roles) {
		String email = identity.emailVerified() && identity.email() != null && !identity.email().isBlank()
				? UserDocument.lowerCaseEmail(identity.email()) : null;
		for (int attempt = 0; attempt < OIDC_USER_ATTEMPTS; attempt++) {
			Optional<UserDocument> user = findOrCreateByOidcOnce(providerId, identity, email, emailLink, roles);
			if (user.isPresent()) {
				return user.get().toAccount();
			}
		}
		throw new IllegalStateException("No OpenCelium user for a login of the OIDC provider " + providerId + " after "
				+ OIDC_USER_ATTEMPTS + " attempts.");
	}

	/**
	 * 1 attempt of the lookup, which reads the users again.
	 *
	 * @param email the verified email of the ID token in lower case, or {@code null} when it has none
	 * @param roles the roles of the role mapping, or {@code null} for a login without role mapping
	 * @return the user, or nothing when a login that runs at the same time changed the users after a read of this
	 *         attempt
	 */
	private Optional<UserDocument> findOrCreateByOidcOnce(String providerId, OidcIdentity identity, String email,
			boolean emailLink, MappedRoles roles) {
		Optional<UserDocument> linked = users.findByOidcLink(identity.issuer(), identity.subject());
		if (linked.isPresent()) {
			return loginRoles.applyTo(requireUnlocked(linked.get()), roles);
		}
		var link = new UserDocument.OidcLink(identity.issuer(), identity.subject());
		Optional<UserDocument> withEmail = email == null ? Optional.empty() : users.findByEmail(email);
		if (withEmail.isPresent()) {
			// An email that the user set itself is not proof that the person of the ID token is that user, so the
			// email link does not use it, and the new user cannot have the email of another user either.
			if (!emailLink || withEmail.get().emailSetByUser()) {
				throw new EmailTakenException();
			}
			Optional<UserDocument> withLink = addOidcLink(requireUnlocked(withEmail.get()), email, link);
			return withLink.isPresent() ? loginRoles.applyTo(withLink.get(), roles) : withLink;
		}
		String username = OidcUsername.of(providerId, identity.subject(), identity.email(), identity.emailVerified(),
				name -> users.findByUsername(name).isPresent());
		try {
			UserDocument made = users.insert(new UserDocument(null, currentTenant.get().value(), username, email, null,
					LoginRoles.rolesOfNewUser(roles), false, clock.instant(), List.of(link)));
			loginRoles.logNewUser(made, roles);
			return Optional.of(made);
		}
		catch (DuplicateKeyException ex) {
			// An index refused the user: the person has a user already, another login took the username or the email
			// after the check, or another login made the user of the OIDC link. The next attempt finds out which.
			return Optional.empty();
		}
	}

	/**
	 * @param email the verified email of the ID token in lower case, which the user must still have at the write
	 * @return the user with the OIDC link, or nothing when the user was locked, deleted or given another email since the
	 *         read, or another user got the link since the read: the next attempt finds out which
	 */
	private Optional<UserDocument> addOidcLink(UserDocument user, String email, UserDocument.OidcLink link) {
		try {
			if (users.addOidcLinkIfUnlocked(user.id(), email, link) == 0) {
				return Optional.empty();
			}
		}
		catch (DuplicateKeyException ex) {
			return Optional.empty();
		}
		return users.findById(user.id());
	}

	private static UserDocument requireUnlocked(UserDocument user) {
		if (user.isLoginRefused()) {
			throw new UserLockedException();
		}
		return user;
	}

}
