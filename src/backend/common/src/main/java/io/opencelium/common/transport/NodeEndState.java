package io.opencelium.common.transport;

/** The state of a node after its end. */
public enum NodeEndState {

	/** The node has its result. */
	DONE,

	/** The node has an error. */
	FAILED,

	/**
	 * The stop of the run ended the node before its result, for example between 2 of its requests, during a condition, or
	 * before or after a script.
	 */
	STOPPED

}
