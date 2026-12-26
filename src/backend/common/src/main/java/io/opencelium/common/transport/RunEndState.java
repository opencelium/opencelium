package io.opencelium.common.transport;

/** The state of a run after its end. */
public enum RunEndState {

	/** The flow came to the end of the order of the workflow. */
	COMPLETED,

	/** An error stopped the run. */
	FAILED,

	/** An OpenCelium user stopped the run, before an error and before the end of the order. */
	STOPPED

}
