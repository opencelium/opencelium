package io.opencelium.core.auth.login;

import java.util.Optional;

import org.springframework.core.convert.ConversionException;
import org.springframework.data.mapping.MappingException;
import org.springframework.data.mapping.model.MappingInstantiationException;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;

import io.opencelium.core.user.UserAccount;
import io.opencelium.core.user.UserService;

final class LoginLookup implements UserDetailsService {

	private final UserService users;

	LoginLookup(UserService users) {
		this.users = users;
	}

	@Override
	public UserDetails loadUserByUsername(String name) {
		try {
			Optional<UserAccount> byUsername = users.findByUsername(name);
			// Also when the username exists: a second read only for an unknown username would show in the time of the
			// answer which usernames exist.
			Optional<UserAccount> byEmail = users.findByEmail(name);
			return byUsername.or(() -> byEmail).map(LoginUser::of)
					.orElseThrow(() -> new UsernameNotFoundException("No OpenCelium user has this name."));
		}
		catch (MappingInstantiationException | MappingException | ConversionException ex) {
			// Not the exception's message or cause: they can quote the values of the document, the password hash too.
			throw new IllegalStateException("The stored OpenCelium user of a login is damaged: it lacks fields or has"
					+ " fields of the wrong type.");
		}
	}

}
