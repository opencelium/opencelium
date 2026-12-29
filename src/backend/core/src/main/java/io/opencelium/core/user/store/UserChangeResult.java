package io.opencelium.core.user.store;

public sealed interface UserChangeResult {

	record Changed(ManagedUser user) implements UserChangeResult {

	}

	record NotFound() implements UserChangeResult {

	}

	record EmailTaken() implements UserChangeResult {

	}

	record RolesSetByLogin() implements UserChangeResult {

	}

	record LastAdmin() implements UserChangeResult {

	}

}
