package io.opencelium.execution.authentication;

/**
 * The stop of 1 run, as the requests of its nodes see it. All nodes of the run share 1 object. The reason of the stop is
 * not in it, because each reason has the same effect on a request.
 */
public final class RunStop {

	/** Stops the run: each new request of its nodes that did not go out yet stays unsent. Nothing takes the stop back. */
	public void set() {
		throw new UnsupportedOperationException("The stop of a node is not implemented yet.");
	}

}
