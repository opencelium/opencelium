package io.opencelium.core.user.store;

public sealed interface UserMakeResult {

	record Made(ManagedUser user) implements UserMakeResult {

	}

	record UsernameTaken() implements UserMakeResult {

	}

	record EmailTaken() implements UserMakeResult {

	}

}
