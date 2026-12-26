package io.opencelium.execution.engine.flow;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import io.opencelium.common.transport.ReportedError;
import io.opencelium.common.transport.RunEndReport;
import io.opencelium.common.transport.RunEndState;
import io.opencelium.execution.authentication.RunStop;
import io.opencelium.execution.engine.ProcessStopReason;

/**
 * The stop sign of 1 run, which all threads of its flow share. The first reason sets it, and nothing takes it back: an error
 * of the run, an OpenCelium user who stops the run, or the process of the run. Each thread looks at it before it starts an
 * entry of the order, so no new node starts after the first reason. The sign also sets the {@link RunStop} of the run, so
 * that an open node sends no new request. A node that is open at this moment comes to its end, and it can add errors of its
 * own.
 * <p>
 * The first reason gives the end state of the run. But a stop by an OpenCelium user or by the process that prevents nothing
 * changes no end state: when the last nodes of the run are open at the stop and send no other request, the run ends as usual.
 * So the sign also remembers if it prevented something.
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

	/** An OpenCelium user stopped the run before each other reason. Guarded by this object. */
	private boolean stoppedByUser;

	/** The error of the process that stopped the run before each other reason, else {@code null}. Guarded by this object. */
	private ReportedError stoppedByProcess;

	/** An entry did not start, or an open node lost a request or its calculation. Guarded by this object. */
	private boolean preventedWork;

	/** The run has its end already, although a node is open. Guarded by this object. */
	private boolean endedBeforeItsNodes;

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
		stoppedByUser = stoppedByUser || !isSet();
		requests.set();
	}

	/**
	 * Stops the run for a reason of its process. Each thread can call it at each time. A run that failed or stopped already
	 * keeps its first reason and gets no error of this one. A run whose first reason this is fails with the error of the
	 * reason, but only when the stop prevented something.
	 *
	 * @param reason why the application stops the run
	 */
	public synchronized void stopByProcess(ProcessStopReason reason) {
		if (!isSet()) {
			stoppedByProcess = errorOf(reason);
		}
		requests.set();
	}

	/**
	 * Stops the run at the end of its longest run time. A run that failed or stopped before this end keeps its first reason. A
	 * run whose first reason this is fails with {@code run-too-long}, but only when the stop prevented something.
	 *
	 * @param time the longest run time of the run, which started with the flow
	 */
	public void stopAfter(LongestRunTime time) {
		throw new UnsupportedOperationException("The stop sign knows no longest run time yet.");
	}

	private static ReportedError errorOf(ProcessStopReason reason) {
		return switch (reason) {
			case PROCESS_ENDED -> new ReportedError(null, null, "process-ended", null,
					"The process of OpenCelium ended during the run.");
			case DATABASE_LOST -> new ReportedError(null, null, "database-lost", null,
					"OpenCelium could not write the run record for some minutes, so it stopped the run.");
		};
	}

	/** @return {@code true} when no new node must start and no new request must go out */
	public synchronized boolean isSet() {
		return failed || stoppedByUser || stoppedByProcess != null;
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
		if (preventedWork && stoppedByUser) {
			return new FlowEnd(RunEndState.STOPPED, errors);
		}
		if (preventedWork && stoppedByProcess != null) {
			return new FlowEnd(RunEndState.FAILED,
					Stream.concat(Stream.of(stoppedByProcess), errors.stream()).limit(RunEndReport.MAX_ERRORS).toList());
		}
		return new FlowEnd(failed ? RunEndState.FAILED : RunEndState.COMPLETED, errors);
	}

	/**
	 * Gives the end of a run whose flow does not come to its end in time, because its process ends. A node that is open at
	 * this moment loses its result, so the stop prevented something in each case. The first reason still decides the end
	 * state.
	 *
	 * @return the end with the errors until now, up to the most errors of a run
	 */
	public synchronized FlowEnd endWithOpenNodes() {
		preventedWork = true;
		endedBeforeItsNodes = true;
		return end();
	}

	/**
	 * @return {@code true} after {@link #endWithOpenNodes}. The process then closes what an open node needs, so an exception
	 *         of the node is no defect, and nobody gets its result.
	 */
	synchronized boolean hasEndedBeforeItsNodes() {
		return endedBeforeItsNodes;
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
	 * Gives the end of a run whose flow never starts, because of a stop by an OpenCelium user or because of errors. A run that
	 * its process stopped before the start of its flow has no end, so nobody uses the result for it.
	 *
	 * @param reasons the errors that the engine found before the flow; empty for a run with only a stop
	 * @return a stopped run when the OpenCelium user stopped it until now, else a failed run; with the errors in each case
	 */
	public synchronized FlowEnd endBeforeTheFlow(List<ReportedError> reasons) {
		return new FlowEnd(stoppedByUser ? RunEndState.STOPPED : RunEndState.FAILED, reasons);
	}

}
