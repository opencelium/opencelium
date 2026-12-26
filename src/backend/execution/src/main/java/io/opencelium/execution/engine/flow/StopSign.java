package io.opencelium.execution.engine.flow;

import java.util.ArrayList;
import java.util.List;

import io.opencelium.common.transport.ReportedError;
import io.opencelium.common.transport.RunEndReport;
import io.opencelium.common.transport.RunEndState;

/**
 * The stop sign of 1 run, which all threads of its flow share. The first error sets it, and nothing takes it back. Each
 * thread looks at it before it starts a node, so no new node starts after the first error. A node that is open at this
 * moment comes to its end, and it can add errors of its own.
 */
public final class StopSign {

	/**
	 * In the order in which the threads give them. The first one is the reason of the stop, but the error of a fault can come
	 * after the error of a node that ended at the same moment. Guarded by this object.
	 */
	private final List<ReportedError> errors = new ArrayList<>();

	/** Guarded by this object. */
	private boolean failed;

	/** Fails the run before its error is known. It needs no memory, so it also works when the memory is the fault. */
	synchronized void set() {
		failed = true;
	}

	/**
	 * Fails the run. A run that failed already keeps its first errors and also gets these ones, up to the most errors that
	 * the report of its end can have.
	 *
	 * @param reasons the errors of 1 node or of the full run, at least 1
	 */
	synchronized void fail(List<ReportedError> reasons) {
		failed = true;
		reasons.stream().limit(RunEndReport.MAX_ERRORS - errors.size()).forEach(errors::add);
	}

	/**
	 * Stops the run for an OpenCelium user. Each thread can call it at each time, also before the flow starts and after its
	 * end. A run that failed or stopped already keeps its first reason.
	 */
	public void stopByUser() {
		throw new UnsupportedOperationException("The stop of a run is not implemented yet.");
	}

	/** @return {@code true} when no new node must start */
	synchronized boolean isSet() {
		return failed;
	}

	/** @return the end of the run, for a caller that waited for the end of each thread of the flow */
	synchronized FlowEnd end() {
		return new FlowEnd(failed ? RunEndState.FAILED : RunEndState.COMPLETED, errors);
	}

}
