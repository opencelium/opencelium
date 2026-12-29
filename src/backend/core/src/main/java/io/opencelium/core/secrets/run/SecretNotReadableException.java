package io.opencelium.core.secrets.run;

import org.springframework.modulith.NamedInterface;

/** Has no cause object, because the text of the cause names the secret. */
@NamedInterface(name = "job-message", propagate = false)
public final class SecretNotReadableException extends RuntimeException {

	SecretNotReadableException(Class<? extends RuntimeException> cause) {
		super("A secret of a run does not exist or does not decrypt: " + cause.getName() + ".");
	}

}
