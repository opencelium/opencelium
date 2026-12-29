package io.opencelium.core.secrets.run;

import org.springframework.modulith.NamedInterface;

@NamedInterface(name = "job-message", propagate = false)
public final class JobMessageTooLargeException extends RuntimeException {

	JobMessageTooLargeException() {
		super("The data of a run is too large for a job message.");
	}

}
