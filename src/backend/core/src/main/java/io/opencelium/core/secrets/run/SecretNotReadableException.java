package io.opencelium.core.secrets.run;

import org.springframework.modulith.NamedInterface;

/**
 * The secret storage does not have a secret of the run, or the secret does not decrypt, so the run has no job message.
 * The message is safe for a log line: it has only the class of the cause. The exception has no cause object, because the
 * text of the cause names the secret.
 */
@NamedInterface(name = "job-message", propagate = false)
public final class SecretNotReadableException extends RuntimeException {

	SecretNotReadableException(Class<? extends RuntimeException> cause) {
		super("A secret of a run does not exist or does not decrypt: " + cause.getName() + ".");
	}

}
