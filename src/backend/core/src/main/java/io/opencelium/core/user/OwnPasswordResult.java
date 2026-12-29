package io.opencelium.core.user;

public sealed interface OwnPasswordResult {

	record Changed() implements OwnPasswordResult {

	}

	record UserNotFound() implements OwnPasswordResult {

	}

	record NotLocal() implements OwnPasswordResult {

	}

	record Locked() implements OwnPasswordResult {

	}

	record WrongPassword() implements OwnPasswordResult {

	}

}
