package io.opencelium.core.auth.shared;

public final class LoginPlacesBusyException extends RuntimeException {

	LoginPlacesBusyException() {
		super("The login got no place.");
	}

}
