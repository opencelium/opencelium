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

@Service
class StoredOidcUserService implements OidcUserService {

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

	private UserAccount findOrCreateByOidc(String providerId, OidcIdentity identity, boolean emailLink,
			MappedRoles roles) {
		// Only a verified email: a person can have an account at an IdP with the email of another person.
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

	private Optional<UserDocument> findOrCreateByOidcOnce(String providerId, OidcIdentity identity, String email,
			boolean emailLink, MappedRoles roles) {
		Optional<UserDocument> linked = users.findByOidcLink(identity.issuer(), identity.subject());
		if (linked.isPresent()) {
			return loginRoles.applyTo(requireUnlocked(linked.get()), roles);
		}
		var link = new UserDocument.OidcLink(identity.issuer(), identity.subject());
		Optional<UserDocument> withEmail = email == null ? Optional.empty() : users.findByEmail(email);
		if (withEmail.isPresent()) {
			// Nobody checked that a user owns an email that it set itself: the email link would log in the person of
			// the ID token as that user.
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
			// Another request took the link, the username or the email after the reads: the next attempt finds out
			// which.
			return Optional.empty();
		}
	}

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
