package io.opencelium.core.secrets.run;

import org.springframework.modulith.NamedInterface;

/** The data of a run is above {@link JobMessageSeal#MAX_DATA_BYTES}, so it has no job message. */
@NamedInterface(name = "job-message", propagate = false)
public final class JobMessageTooLargeException extends RuntimeException {

	JobMessageTooLargeException() {
		super("The data of a run is too large for a job message.");
	}

}
