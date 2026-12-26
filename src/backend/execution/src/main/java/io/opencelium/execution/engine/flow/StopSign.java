package io.opencelium.execution.engine.flow;

import java.util.ArrayList;
import java.util.List;

import io.opencelium.common.transport.ReportedError;
import io.opencelium.common.transport.RunEndReport;
import io.opencelium.common.transport.RunEndState;
import io.opencelium.execution.authentication.RunStop;
import io.opencelium.execution.engine.ProcessStopReason;

/**
 * The stop sign of 1 run, which all threads of its flow share. The first reason sets it, and nothing takes it back: an error
 * of the run, or an OpenCelium user who stops the run. Each thread looks at it before it starts an entry of the order, so no
 * new node starts after the first reason. The sign also sets the {@link RunStop} of the run, so that an open node sends no
 * new request. A node that is open at this moment comes to its end, and it can add errors of its own.
 * <p>
 * The first reason gives the end state of the run. But a stop by an OpenCelium user that prevents nothing changes no end
 * state: when the last nodes of the run are open at the stop and send no other request, the run ends as usual. So the sign
 * also remembers if it prevented something.
 */
public final class StopSign {

	private final RunStop requests = new RunStop();

	/**
	 * In the order in which the threads give them. The first one is the first error of the run, but the error of a fault can
	 * come after the error of a node that ended at the same moment. Guarded by this object.
	 */
	private final List<ReportedError> errors = new ArrayList<>();

	/** Guarded by this object. */
	private boolean failed;

	/** An OpenCelium user stopped the run before its first error. Guarded by this object. */
	private boolean stoppedByUser;

	/** An entry did not start, or an open node lost a request or its calculation. Guarded by this object. */
	private boolean preventedWork;

	/** Fails the run before its error is known. It needs no memory, so it also works when the memory is the fault. */
	synchronized void set() {
		failed = true;
		requests.set();
	}

	/**
	 * Fails the run. A run that failed or stopped already keeps its first reason and also gets these errors, up to the most
	 * errors that the report of its end can have.
	 *
	 * @param reasons the errors of 1 node or of the full run, at least 1
	 */
	synchronized void fail(List<ReportedError> reasons) {
		set();
		reasons.stream().limit(RunEndReport.MAX_ERRORS - errors.size()).forEach(errors::add);
	}

	/**
	 * Stops the run for an OpenCelium user. Each thread can call it at each time, also before the flow starts and after its
	 * end. A run that failed or stopped already keeps its first reason.
	 */
	public synchronized void stopByUser() {
		stoppedByUser = stoppedByUser || !failed;
		requests.set();
	}

	/**
	 * Stops the run for a reason of its process. Each thread can call it at each time. A run that failed or stopped already
	 * keeps its first reason and gets no error of this one. A run whose first reason this is fails with the error of the
	 * reason, but only when the stop prevented something.
	 *
	 * @param reason why the application stops the run
	 */
	public void stopByProcess(ProcessStopReason reason) {
		throw new UnsupportedOperationException();
	}

	/** @return {@code true} when no new node must start and no new request must go out */
	public synchronized boolean isSet() {
		return failed || stoppedByUser;
	}

	/**
	 * @return the stop of the requests of the run. The sign sets it together with itself, for each reason, and nothing else
	 *         must set it.
	 */
	public RunStop ofTheRequests() {
		return requests;
	}

	/**
	 * Asks for the start of the next entry of the order. An entry that must not start is work that the sign prevents.
	 *
	 * @return {@code true} when the entry must not start
	 */
	synchronized boolean preventsTheNextEntry() {
		preventedWork = preventedWork || isSet();
		return isSet();
	}

	/** Remembers a node that the {@link RunStop} ended before its result. */
	synchronized void preventedTheResultOfANode() {
		preventedWork = true;
	}

	/** @return the end of the run, for a caller that waited for the end of each thread of the flow */
	synchronized FlowEnd end() {
		RunEndState usual = failed ? RunEndState.FAILED : RunEndState.COMPLETED;
		return new FlowEnd(stoppedByUser && preventedWork ? RunEndState.STOPPED : usual, errors);
	}

	/**
	 * Gives the end of a run whose flow started, and that has an internal error outside the walk of the flow. The first
	 * reason still decides the end state.
	 *
	 * @param defect the internal error
	 * @return the end with the errors until now and with this one, up to the most errors of a run
	 */
	public synchronized FlowEnd endWithADefect(ReportedError defect) {
		fail(List.of(defect));
		return end();
	}

	/**
	 * Gives the end of a run whose flow never starts, because of a stop by an OpenCelium user or because of errors.
	 *
	 * @param reasons the errors that the engine found before the flow; empty for a run with only a stop
	 * @return a stopped run when the OpenCelium user stopped it until now, else a failed run; with the errors in each case
	 */
	public synchronized FlowEnd endBeforeTheFlow(List<ReportedError> reasons) {
		return new FlowEnd(stoppedByUser ? RunEndState.STOPPED : RunEndState.FAILED, reasons);
	}

}
