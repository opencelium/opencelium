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
 * that stops the run, an OpenCelium user who stops the run, the process of the run, or the end of the longest run time. Each
 * thread looks at it before it starts an entry of the order, so no new node starts after the first reason. The sign also
 * sets the {@link RunStop} of the run, so that an open node sends no new request and starts no new script. A node that is
 * open at this moment comes to its end, and it can add errors of its own.
 * <p>
 * The first reason gives the end state of the run. But a stop by an OpenCelium user, by the process or by the longest run
 * time that prevents nothing changes no end state: when the last nodes of the run are open at the stop, and send no other
 * request and start no other script, the run ends as usual. So the sign also remembers if it prevented something. The
 * {@link RunStop} remembers this for a script, because a node with the error of 1 script can lose another script.
 * <p>
 * Nobody tells the sign that the longest run time is over. So the sign and its {@link RunStop} compare it with the clock at
 * each look, and the sign also does it before it takes another reason. Thus a reason after the end of the time is never the
 * first one, also when no thread looked at the sign between the 2.
 */
public final class StopSign {

	/** {@code null} before the flow. Volatile, because the {@link RunStop} reads it without the lock of this object. */
	private volatile LongestRunTime longestRunTime;

	private final RunStop requests = new RunStop(this::isAfterTheLongestRunTime);

	/**
	 * In the order in which the threads give them. The first one is the first error of the run, but the error of a fault can
	 * come after the error of a node that ended at the same moment. Guarded by this object.
	 */
	private final List<ReportedError> errors = new ArrayList<>();

	/**
	 * The errors of the nodes whose failure does not stop the run, in the order in which these nodes ended. Guarded by this
	 * object.
	 */
	private final List<ReportedError> acceptedErrors = new ArrayList<>();

	/** Guarded by this object. */
	private boolean failed;

	/** An OpenCelium user stopped the run before each other reason. Guarded by this object. */
	private boolean stoppedByUser;

	/**
	 * The error of the process or of the longest run time, when it stopped the run before each other reason, else
	 * {@code null}. Guarded by this object.
	 */
	private ReportedError stoppedWith;

	/** An entry did not start, or an open node lost a request, a script or its calculation. Guarded by this object. */
	private boolean preventedWork;

	/** The run has its end already, although a node is open. Guarded by this object. */
	private boolean endedBeforeItsNodes;

	/** Fails the run before its error is known. It also works when the JVM has no memory, which can be the fault. */
	synchronized void set() {
		lookAtTheClock();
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
	 * Keeps the error of a node whose failure does not stop the run, up to the most errors that the report of its end can
	 * have. It sets no sign, and it is no reason for the end state.
	 *
	 * @param error the error of the failed request of the node
	 */
	synchronized void addAcceptedError(ReportedError error) {
		if (acceptedErrors.size() < RunEndReport.MAX_ERRORS) {
			acceptedErrors.add(error);
		}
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
			stoppedWith = errorOf(reason);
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
		longestRunTime = time;
	}

	/**
	 * Takes no lock of this object. The {@link RunStop} asks this while it holds its own lock, and this object sets the
	 * {@link RunStop} while it holds its lock, so 2 threads could wait for each other for all time.
	 */
	private boolean isAfterTheLongestRunTime() {
		LongestRunTime time = longestRunTime;
		return time != null && time.isOver();
	}

	/** Makes the end of the longest run time the first reason, when the run has no other one. The caller holds the lock. */
	private void lookAtTheClock() {
		if (!hasAReason() && isAfterTheLongestRunTime()) {
			stoppedWith = longestRunTime.error();
			requests.set();
		}
	}

	/** The caller holds the lock. */
	private boolean hasAReason() {
		return failed || stoppedByUser || stoppedWith != null;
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
		lookAtTheClock();
		return hasAReason();
	}

	/**
	 * @return the stop of the requests and of the scripts of the run. The sign sets it together with itself, for each reason.
	 *         Only at the end of the longest run time, it can be set before the sign. Nothing else must set it.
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
		// Only 1 look: the longest run time can end between 2 looks, and they would then give different answers.
		boolean prevented = isSet();
		preventedWork = preventedWork || prevented;
		return prevented;
	}

	/**
	 * Remembers a node that the {@link RunStop} ended before its result. When the {@link RunStop} saw the end of the longest
	 * run time, this can be the first call after it, and also the last one before the end of the run.
	 */
	synchronized void preventedTheResultOfANode() {
		lookAtTheClock();
		preventedWork = true;
	}

	/** @return the end of the run, for a caller that waited for the end of each thread of the flow */
	synchronized FlowEnd end() {
		boolean prevented = preventedWork || requests.preventedAScript();
		if (prevented && stoppedByUser) {
			return endWith(RunEndState.STOPPED, errors);
		}
		if (prevented && stoppedWith != null) {
			return failedWithTheReasonAnd(errors);
		}
		return endWith(failed ? RunEndState.FAILED : RunEndState.COMPLETED, errors);
	}

	/** The reason that stopped the run comes first, and the later errors after it. The caller holds the lock. */
	private FlowEnd failedWithTheReasonAnd(List<ReportedError> laterErrors) {
		return endWith(RunEndState.FAILED, Stream.concat(Stream.of(stoppedWith), laterErrors.stream()).toList());
	}

	/** The accepted errors come last, so that the most errors of a run never hide its reason. The caller holds the lock. */
	private FlowEnd endWith(RunEndState state, List<ReportedError> otherErrors) {
		return new FlowEnd(state,
				Stream.concat(otherErrors.stream(), acceptedErrors.stream()).limit(RunEndReport.MAX_ERRORS).toList());
	}

	/**
	 * Gives the end of a run that does not come to its end in time, because its process ends. A node that is open at this
	 * moment loses its result, and a flow that did not start yet never starts, so the stop prevented something in each case.
	 * The first reason still decides the end state.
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
	 * Gives the end of a run whose flow never starts, because of a stop or because of errors.
	 *
	 * @param reasons the errors that the engine found before the flow; empty for a run with only a stop
	 * @return a stopped run when an OpenCelium user stopped it before its process, else a failed run. The errors are the
	 *         reasons, and for a run that its process stopped first, the error of this stop comes before them.
	 */
	public synchronized FlowEnd endBeforeTheFlow(List<ReportedError> reasons) {
		if (stoppedByUser) {
			return new FlowEnd(RunEndState.STOPPED, reasons);
		}
		return stoppedWith == null ? new FlowEnd(RunEndState.FAILED, reasons) : failedWithTheReasonAnd(reasons);
	}

}
