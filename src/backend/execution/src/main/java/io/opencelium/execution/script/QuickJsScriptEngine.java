package io.opencelium.execution.script;

import java.util.List;

/**
 * The script engine with QuickJS in a sandbox. It is no Spring component, because core makes it only in the self-host mode
 * and a worker makes none.
 * <p>
 * It gets no clock and no source of threads from its caller: the time limit stops a real calculation of QuickJS on a real
 * thread, so only real time can measure it.
 */
public final class QuickJsScriptEngine implements ScriptEngine, AutoCloseable {

	/** Makes the script engine with the number of threads for this process. */
	public QuickJsScriptEngine() {
	}

	/** @param threads the number of checks that run at the same time */
	QuickJsScriptEngine(int threads) {
	}

	/**
	 * @param processors   the number of processors of the process
	 * @param maxHeapBytes the largest memory of the process
	 * @return the number of threads: the memory limits of all of them together are an eighth of the memory or less, with 1
	 *         thread as the minimum and 1 thread for each processor as the maximum
	 */
	static int poolSize(int processors, long maxHeapBytes) {
		throw new UnsupportedOperationException();
	}

	@Override
	public ScriptCheck check(String code, List<InputName> inputs, WaitBudget wait) {
		throw new UnsupportedOperationException();
	}

	/** Ends the threads. A caller that waits for a thread or for the end of its check does not wait any longer. */
	@Override
	public void close() {
	}

}
