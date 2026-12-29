package io.opencelium.core.user;

public sealed interface OwnEmailResult {

	record Changed() implements OwnEmailResult {

	}

	record UserNotFound() implements OwnEmailResult {

	}

	record NotLocal() implements OwnEmailResult {

	}

	record Locked() implements OwnEmailResult {

	}

	record WrongPassword() implements OwnEmailResult {

	}

	record EmailTaken() implements OwnEmailResult {

	}

}
