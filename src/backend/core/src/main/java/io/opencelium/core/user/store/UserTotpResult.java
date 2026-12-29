package io.opencelium.core.user.store;

import java.util.List;

import io.opencelium.common.secret.SecretReference;

public sealed interface UserTotpResult {

	record Removed(String userId, List<SecretReference> secrets) implements UserTotpResult {

		public Removed {
			secrets = List.copyOf(secrets);
		}

	}

	record NoTotpData() implements UserTotpResult {

	}

	record NotFound() implements UserTotpResult {

	}

}
