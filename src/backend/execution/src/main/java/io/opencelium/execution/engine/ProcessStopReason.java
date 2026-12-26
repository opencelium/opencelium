package io.opencelium.execution.engine;

/** Why the application around the engine stops open runs of its process. No OpenCelium user asked for such a stop. */
public enum ProcessStopReason {

	/** The process ends as planned. The run gets the error {@code process-ended}. */
	PROCESS_ENDED,

	/**
	 * The application could not write the run record for some minutes. The usual cause is a database that does not answer. But
	 * it can also be a failure of the writes of only this run, or a sleep of the machine. The run gets the error
	 * {@code database-lost}.
	 */
	DATABASE_LOST

}
