package io.opencelium.execution.engine;

/** Why the application around the engine stops open runs of its process. No OpenCelium user asked for such a stop. */
public enum ProcessStopReason {

	/** The process ends as planned. The run gets the error {@code process-ended}. */
	PROCESS_ENDED,

	/** The run record takes no change of the run any more. The run gets the error {@code database-lost}. */
	DATABASE_LOST

}
