package io.opencelium.core.secrets.run;

import org.springframework.modulith.NamedInterface;

/** The secret storage does not have a secret of the run, or the secret does not decrypt, so the run has no job message. */
@NamedInterface(name = "job-message", propagate = false)
public final class SecretNotReadableException extends RuntimeException {

	SecretNotReadableException() {
		super("A secret of a run does not exist or does not decrypt.");
	}

}
