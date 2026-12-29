package io.opencelium.core.user;

public final class UserLockedException extends RuntimeException {

	public UserLockedException() {
		super("The OpenCelium user of the login is locked.");
	}

}
