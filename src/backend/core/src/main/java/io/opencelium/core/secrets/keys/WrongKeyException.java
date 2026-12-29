package io.opencelium.core.secrets.keys;

public final class WrongKeyException extends RuntimeException {

	WrongKeyException(String message, Throwable cause) {
		super(message, cause);
	}

}
