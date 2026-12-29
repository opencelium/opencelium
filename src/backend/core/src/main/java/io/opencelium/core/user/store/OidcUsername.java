package io.opencelium.core.user.store;

import java.util.function.Predicate;

final class OidcUsername {

	private static final String SEPARATOR = "-";

	private OidcUsername() {
	}

	static String of(String providerId, String subject, String email, boolean emailVerified,
			Predicate<String> taken) {
		String base = emailVerified && email != null && !email.isBlank() ? email : providerId + SEPARATOR + subject;
		String username = base;
		for (int number = 1; taken.test(username); number++) {
			username = base + SEPARATOR + number;
		}
		return username;
	}

}
