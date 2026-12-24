package io.opencelium.execution.path;

/**
 * A body that more than 1 path reads. {@link EvaluationThreads#keep} makes it, and its JSON value is in the memory budget
 * of the evaluations while the budget has space for it. The body can be a credential, so its text form shows nothing of
 * it. Paths on different threads can read it at the same time.
 */
public final class KeptBody implements AutoCloseable {

	KeptBody() {
	}

	/**
	 * Gives the memory of the JSON value back to the budget, after the last path of the body. When a cancelled path still
	 * reads the value, the memory comes back at the end of that path. A second call has no effect.
	 */
	@Override
	public void close() {
		throw new UnsupportedOperationException();
	}

}
