package io.opencelium.execution.engine.flow;

import java.time.Duration;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import io.opencelium.common.transport.ReportedError;
import io.opencelium.common.transport.RunEndReport;
import io.opencelium.common.transport.RunEndState;
import io.opencelium.execution.authentication.RunStop;
import io.opencelium.execution.engine.ProcessStopReason;

public final class StopSign {

	/** {@code null} before the flow. Volatile, because {@link #isAfterTheLongestRunTime} reads it without the lock. */
	private volatile LongestRunTime longestRunTime;

	private final RunStop requests = new RunStop(this::isAfterTheLongestRunTime);

	private final List<ReportedError> errors = new ArrayList<>();

	private final List<ReportedError> acceptedErrors = new ArrayList<>();

	private boolean failed;

	private boolean stoppedByUser;

	private ReportedError stoppedWith;

	private boolean preventedWork;

	private boolean endedBeforeItsNodes;

	/** Must also work when the JVM has no memory, which can be the fault that stops the run. */
	synchronized void set() {
		lookAtTheClock();
		failed = true;
		requests.set();
	}

	synchronized void fail(List<ReportedError> reasons) {
		set();
		reasons.stream().limit(RunEndReport.MAX_ERRORS - errors.size()).forEach(errors::add);
	}

	synchronized void addAcceptedError(ReportedError error) {
		if (acceptedErrors.size() < RunEndReport.MAX_ERRORS) {
			acceptedErrors.add(error);
		}
	}

	public synchronized void stopByUser() {
		stoppedByUser = stoppedByUser || !isSet();
		requests.set();
	}

	public synchronized void stopByProcess(ProcessStopReason reason) {
		if (!isSet()) {
			stoppedWith = errorOf(reason);
		}
		requests.set();
	}

	public void stopAfter(LongestRunTime time) {
		longestRunTime = time;
	}

	/**
	 * Must take no lock of this object: the {@link RunStop} asks it under its own lock, and this object sets the
	 * {@link RunStop} under its lock. 2 threads could then wait for each other for all time.
	 */
	private boolean isAfterTheLongestRunTime() {
		LongestRunTime time = longestRunTime;
		return time != null && time.isOver();
	}

	/** A wait must not be longer than this, because nothing wakes its thread at the end of the longest run time. */
	Duration timeLeft() {
		LongestRunTime time = longestRunTime;
		return time == null ? ChronoUnit.FOREVER.getDuration() : time.left();
	}

	/**
	 * Must come before each other reason, so that a reason after the end of the time is never the first one, also when
	 * no thread looked at the clock in between.
	 */
	private void lookAtTheClock() {
		if (!hasAReason() && isAfterTheLongestRunTime()) {
			stoppedWith = longestRunTime.error();
			requests.set();
		}
	}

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

	public synchronized boolean isSet() {
		lookAtTheClock();
		return hasAReason();
	}

	/**
	 * Nothing else may set it. At the end of the longest run time, it can be set before the sign, because it asks for
	 * the time itself.
	 */
	public RunStop ofTheRequests() {
		return requests;
	}

	synchronized boolean preventsTheNextEntry() {
		// Only 1 look: the longest run time can end between 2 looks, and they would then give different answers.
		boolean prevented = isSet();
		preventedWork = preventedWork || prevented;
		return prevented;
	}

	synchronized void preventedTheResultOfANode() {
		// The RunStop can see the end of the longest run time before the sign does, and this can be the last call
		// before the end of the run.
		lookAtTheClock();
		preventedWork = true;
	}

	/**
	 * A stop that prevented nothing does not change the end state: the last nodes of the run can be open at the stop
	 * and end as usual.
	 */
	synchronized FlowEnd end() {
		if (requests.preventedATry() || requests.preventedARequest()) {
			// The failed node can continue as the last one of the run, and then nothing else looks at the clock.
			lookAtTheClock();
		}
		boolean prevented = preventedWork || requests.preventedAScript() || requests.preventedATry()
				|| requests.preventedARequest();
		if (prevented && stoppedByUser) {
			return endWith(RunEndState.STOPPED, errors);
		}
		if (prevented && stoppedWith != null) {
			return failedWithTheReasonAnd(errors);
		}
		return endWith(failed ? RunEndState.FAILED : RunEndState.COMPLETED, errors);
	}

	private FlowEnd failedWithTheReasonAnd(List<ReportedError> laterErrors) {
		return endWith(RunEndState.FAILED, Stream.concat(Stream.of(stoppedWith), laterErrors.stream()).toList());
	}

	/** The limit cuts the accepted errors first, so that the most errors of a run never hide its reason. */
	private FlowEnd endWith(RunEndState state, List<ReportedError> otherErrors) {
		List<ReportedError> reasons = otherErrors.stream().limit(RunEndReport.MAX_ERRORS).toList();
		return new FlowEnd(state, reasons,
				acceptedErrors.stream().limit(RunEndReport.MAX_ERRORS - reasons.size()).toList());
	}

	public synchronized FlowEnd endWithOpenNodes() {
		// An open node loses its result, and a flow that did not start never starts.
		preventedWork = true;
		endedBeforeItsNodes = true;
		return end();
	}

	/**
	 * The process then closes what an open node needs, for example the key of the run, so an exception of the node is
	 * no defect.
	 */
	public synchronized boolean hasEndedBeforeItsNodes() {
		return endedBeforeItsNodes;
	}

	public synchronized FlowEnd endWithADefect(ReportedError defect) {
		fail(List.of(defect));
		return end();
	}

	public synchronized FlowEnd endBeforeTheFlow(List<ReportedError> reasons) {
		if (stoppedByUser) {
			return new FlowEnd(RunEndState.STOPPED, reasons);
		}
		return stoppedWith == null ? new FlowEnd(RunEndState.FAILED, reasons) : failedWithTheReasonAnd(reasons);
	}

}
