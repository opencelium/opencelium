package io.opencelium.core.user.store;

public sealed interface UserPasswordResult {

	/**
	 * {@code userId} is the ID of the user document: the ID in the path can be in upper case, and then no session
	 * record has it.
	 */
	record Replaced(String userId) implements UserPasswordResult {

	}

	record NotFound() implements UserPasswordResult {

	}

	record NotLocal() implements UserPasswordResult {

	}

}
