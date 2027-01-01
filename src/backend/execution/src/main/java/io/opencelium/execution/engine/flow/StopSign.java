package io.opencelium.execution.engine.flow;

import java.time.Duration;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;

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

	/** No reason of the run: the next process continues it. */
	private boolean processEnds;

	private ReportedError stoppedWith;

	private boolean preventedWork;

	private boolean endedBeforeItsNodes;

	/** A node has no end, because the next process executes it again. */
	private boolean leftANodeOpen;

	/** {@code null} before the end of the run. */
	private @Nullable Boolean staysOpen;

	/** Must also work when the JVM has no memory, which can be the fault that stops the run. */
	synchronized void set() {
		lookAtTheClock();
		failed = true;
		requests.endTheRun();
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
		lookAtTheClock();
		if (!hasAReason()) {
			stoppedByUser = true;
			requests.endTheRun();
		}
		requests.set();
	}

	public synchronized void stopByProcess(ProcessStopReason reason) {
		lookAtTheClock();
		switch (reason) {
			case PROCESS_ENDED -> {
				if (!hasAReason()) {
					requests.leaveItsNodesOpen();
				}
				processEnds = true;
			}
			case DATABASE_LOST -> {
				if (!hasAReason()) {
					stoppedWith = new ReportedError(null, null, "database-lost", null,
							"OpenCelium could not write the run record for some minutes, so it stopped the run.");
					requests.endTheRun();
				}
			}
		}
		requests.set();
	}

	/** For a run that this process cannot continue, because an earlier one ended during it. */
	public static ReportedError errorOfAnEndedProcess() {
		return new ReportedError(null, null, "process-ended", null, "The process of OpenCelium ended during the run.");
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
			requests.endTheRun();
			requests.set();
		}
	}

	private boolean hasAReason() {
		return failed || stoppedByUser || stoppedWith != null;
	}

	public synchronized boolean isSet() {
		lookAtTheClock();
		return processEnds || hasAReason();
	}

	/** The run gets no end here, and the next process continues it. {@code false} before the end of the run. */
	public synchronized boolean leavesTheRunOpen() {
		return Boolean.TRUE.equals(staysOpen);
	}

	/**
	 * Only the first end decides, together with its state, so that a later reason or end of the process changes nothing.
	 * A node without an end keeps the run open, also with another reason.
	 */
	private void decideIfTheRunStaysOpen(boolean prevented) {
		if (staysOpen == null) {
			staysOpen = leftANodeOpen || prevented && processEnds && !hasAReason();
		}
	}

	/** The errors of 1 node in its rounds. They are accepted when none of them stops the run. */
	public synchronized ErrorsOfANode errorsOf(String alias, List<Integer> rounds) {
		List<ReportedError> stopping = ofTheNode(errors, alias, rounds);
		return stopping.isEmpty() ? new ErrorsOfANode(ofTheNode(acceptedErrors, alias, rounds), true)
				: new ErrorsOfANode(stopping, false);
	}

	private static List<ReportedError> ofTheNode(List<ReportedError> errors, String alias, List<Integer> rounds) {
		return errors.stream()
			.filter(error -> alias.equals(error.alias()) && rounds.equals(error.rounds()))
			.toList();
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
	 * {@code true} when only the end of the process stops the run: the next process executes the node again, so it gets
	 * no end here.
	 */
	synchronized boolean leavesTheNodeOpen() {
		lookAtTheClock();
		boolean open = processEnds && !hasAReason();
		leftANodeOpen |= open;
		return open;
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
		decideIfTheRunStaysOpen(prevented);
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

	private FlowEnd endWith(RunEndState state, List<ReportedError> otherErrors) {
		return FlowEnd.limited(state, otherErrors, acceptedErrors);
	}

	/** For the end of the process: an open node gets no result here, and a flow that did not start never starts. */
	public synchronized void endWithOpenNodes() {
		preventedWork = true;
		endedBeforeItsNodes = true;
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
		// So that a run without a start stays open too, when only the end of the process stops it.
		decideIfTheRunStaysOpen(true);
		if (stoppedByUser) {
			return new FlowEnd(RunEndState.STOPPED, reasons);
		}
		return stoppedWith == null ? new FlowEnd(RunEndState.FAILED, reasons) : failedWithTheReasonAnd(reasons);
	}

}
