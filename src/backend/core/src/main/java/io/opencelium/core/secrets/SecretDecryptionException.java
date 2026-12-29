package io.opencelium.core.secrets;

public final class SecretDecryptionException extends RuntimeException {

	SecretDecryptionException(String message, Throwable cause) {
		super(message, cause);
	}

}
