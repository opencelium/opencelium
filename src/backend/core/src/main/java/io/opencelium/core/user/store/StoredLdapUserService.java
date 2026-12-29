package io.opencelium.core.user.store;

import java.time.Clock;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.tenant.CurrentTenant;
import io.opencelium.core.user.EmailTakenException;
import io.opencelium.core.user.LdapIdentity;
import io.opencelium.core.user.LdapUser;
import io.opencelium.core.user.LdapUserService;
import io.opencelium.core.user.MappedRoles;
import io.opencelium.core.user.UserLockedException;
import io.opencelium.core.user.UsernameTakenException;

@Service
class StoredLdapUserService implements LdapUserService {

	private static final int LDAP_USER_ATTEMPTS = 3;

	private final UserRepository users;

	private final CurrentTenant currentTenant;

	private final Clock clock;

	private final LoginRoles loginRoles;

	StoredLdapUserService(UserRepository users, CurrentTenant currentTenant, Clock clock, LoginRoles loginRoles) {
		this.users = users;
		this.currentTenant = currentTenant;
		this.clock = clock;
		this.loginRoles = loginRoles;
	}

	@Override
	public LdapUser findOrCreateByLdapLink(LdapIdentity identity) {
		return findOrCreate(identity, null);
	}

	@Override
	public LdapUser findOrCreateByLdapLink(LdapIdentity identity, MappedRoles roles) {
		Objects.requireNonNull(roles, "roles");
		return findOrCreate(identity, roles);
	}

	private LdapUser findOrCreate(LdapIdentity identity, MappedRoles roles) {
		var link = new UserDocument.LdapLink(identity.directoryId(), identity.dn());
		String email = identity.email() == null || identity.email().isBlank() ? null
				: UserDocument.lowerCaseEmail(identity.email());
		for (int attempt = 0; attempt < LDAP_USER_ATTEMPTS; attempt++) {
			Optional<UserDocument> user = findOrCreateByLdapLinkOnce(link, identity.username(), email, roles);
			if (user.isPresent()) {
				return ldapUserOf(user.get());
			}
		}
		throw new IllegalStateException("No OpenCelium user for an LDAP login after " + LDAP_USER_ATTEMPTS
				+ " attempts.");
	}

	private Optional<UserDocument> findOrCreateByLdapLinkOnce(UserDocument.LdapLink link, String username,
			String email, MappedRoles roles) {
		Optional<UserDocument> linked = users.findByLdapLink(link);
		if (linked.isPresent()) {
			if (linked.get().isLoginRefused()) {
				throw new UserLockedException();
			}
			return loginRoles.applyTo(linked.get(), roles);
		}
		// A login looks for a username before an email, so a username that is the email of another user would take the
		// login of that user.
		if (users.findByUsername(username).isPresent()
				|| users.findByEmail(UserDocument.lowerCaseEmail(username)).isPresent()) {
			throw new UsernameTakenException();
		}
		if (email != null && users.findByEmail(email).isPresent()) {
			throw new EmailTakenException();
		}
		try {
			UserDocument made = users.insert(new UserDocument(null, currentTenant.get().value(), username, email, null,
					LoginRoles.rolesOfNewUser(roles), false, clock.instant(), List.of(), null, link));
			loginRoles.logNewUser(made, roles);
			return Optional.of(made);
		}
		catch (DuplicateKeyException ex) {
			// Another request took the link, the username or the email after the reads: the next attempt finds out
			// which.
			return Optional.empty();
		}
	}

	private static LdapUser ldapUserOf(UserDocument user) {
		return new LdapUser(user.id(), TenantId.of(user.tenantId()), user.username(), user.roles());
	}

}
