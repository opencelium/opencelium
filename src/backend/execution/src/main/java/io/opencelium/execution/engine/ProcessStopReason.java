package io.opencelium.execution.engine;

public enum ProcessStopReason {

	PROCESS_ENDED,

	/**
	 * Not always a lost database: only the writes of 1 run can fail, or the machine slept. Stop only the runs that are
	 * cut off from their run record.
	 */
	DATABASE_LOST

}
