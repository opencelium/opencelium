package io.opencelium.execution.engine.intake;

import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.jspecify.annotations.Nullable;

import io.opencelium.common.transport.CurrentRounds;
import io.opencelium.common.transport.NodeEndReport;
import io.opencelium.common.transport.ReportedError;
import io.opencelium.common.transport.RunEndReport;
import io.opencelium.common.transport.RunEndState;
import io.opencelium.common.transport.RunReports;
import io.opencelium.execution.engine.ProcessStopReason;
import io.opencelium.execution.engine.flow.FlowEnd;
import io.opencelium.execution.engine.flow.StopSign;
import io.opencelium.execution.engine.shared.InternalErrors;
import io.opencelium.execution.secrets.RunKey;

final class OpenRun implements RunReports {

	/** In real time, because nothing wakes a thread when an injected clock comes to a time. */
	private static final Duration TIME_BETWEEN_2_LOOKS = Duration.ofMillis(20);

	private final StopSign stop = new StopSign();

	private final RunReports reports;

	private final ReportedError internalError = InternalErrors.inAdvance();

	/** Read without a lock, as {@link #nodes}: the intake sets both before another thread can find this object. */
	private RunKey key;

	private List<String> nodes = List.of();

	/**
	 * Made before the thread of the run starts, and again before the report of the start of the run, because the JVM
	 * can have no memory for a report at the end. For the same reason, {@link #endWithItsThread} must make no new
	 * object.
	 */
	private RunEndReport endInAdvance;

	private final CountDownLatch lastReport = new CountDownLatch(1);

	private boolean ended;

	OpenRun(RunReports reports) {
		this.reports = reports;
	}

	void setKey(RunKey key) {
		this.key = key;
	}

	synchronized void setNodes(String run, List<String> nodes) {
		this.nodes = nodes;
		endInAdvance = failedWithTheInternalError(run, nodes);
	}

	private RunEndReport failedWithTheInternalError(String run, List<String> nodesWithoutAStart) {
		return new RunEndReport(run, RunEndState.FAILED, List.of(internalError), nodesWithoutAStart);
	}

	StopSign stopSign() {
		return stop;
	}

	boolean stopByProcess(ProcessStopReason reason) {
		stop.stopByProcess(reason);
		return !isOver();
	}

	void awaitTheEnd(String run, InstantSource clock, Instant limit) {
		boolean interrupted = false;
		while (!isOver()) {
			if (interrupted || !clock.instant().isBefore(limit)) {
				// After the limit, without a wait before it: the caller ends the open runs 1 after the other, and there
				// can be some thousand.
				giveUp(run);
			}
			// Also after giveUp, which does nothing while the thread of the run gives the report of the end.
			interrupted |= waitWasInterrupted();
		}
		if (interrupted) {
			Thread.currentThread().interrupt();
		}
	}

	private boolean isOver() {
		return lastReport.getCount() == 0;
	}

	private boolean waitWasInterrupted() {
		try {
			lastReport.await(TIME_BETWEEN_2_LOOKS.toNanos(), TimeUnit.NANOSECONDS);
			return false;
		}
		catch (InterruptedException interrupted) {
			return true;
		}
	}

	/** Without a report: the run stays open, and the next process continues it. */
	private void giveUp(String run) {
		if (!takeTheEnd()) {
			return;
		}
		try {
			// Before the close of the key, so that a node that ends later saves nothing and reports no defect.
			stop.endWithOpenNodes();
			// Before the sign for the waiting caller, so that nobody who waits for the end finds an open key. The thread
			// of the run can still wait for its request for a long time, and it needs no secret after it.
			key.close();
		}
		catch (RuntimeException | Error failure) {
			logTheFailure(run, failure);
		}
		finally {
			lastReport.countDown();
		}
	}

	void endBeforeTheFlow(String run, List<ReportedError> errors) {
		FlowEnd end = stop.endBeforeTheFlow(errors);
		runEnded(new RunEndReport(run, end.state(), end.errors(), nodes));
	}

	void endWithItsThread(String run) {
		RunEndReport end;
		synchronized (this) {
			end = endInAdvance;
			if (!takeTheEnd()) {
				return;
			}
		}
		giveTheEnd(run, end);
	}

	void endWithoutAThread() {
		if (takeTheEnd()) {
			lastReport.countDown();
		}
	}

	void logTheFailure(String run, Throwable failure) {
		InternalErrors.tryToLog(run, internalError, failure);
	}

	private void giveTheEnd(String run, RunEndReport end) {
		try {
			reports.runEnded(end);
		}
		catch (RuntimeException | Error failure) {
			// No second report, because nobody knows what the application did before its failure. Nothing comes out of
			// the call, so that the caller can end the other runs.
			logTheFailure(run, failure);
		}
		finally {
			lastReport.countDown();
		}
	}

	private synchronized boolean takeTheEnd() {
		boolean first = !ended;
		ended = true;
		return first;
	}

	private synchronized boolean hasEnded() {
		return ended;
	}

	@Override
	public void jobMessageRefused(String run) {
		reports.jobMessageRefused(run);
	}

	/** Keeps the lock during the report, so that the end of the process never ends the run at the same time. */
	@Override
	public synchronized void runStarted(String run, List<String> nodes, @Nullable Instant at) {
		if (!ended) {
			RunEndReport afterTheStart = failedWithTheInternalError(run, List.of());
			reports.runStarted(run, nodes, at);
			endInAdvance = afterTheStart;
		}
	}

	@Override
	public void nodeStarted(String run, String alias, CurrentRounds rounds, @Nullable Instant at) {
		if (!hasEnded()) {
			reports.nodeStarted(run, alias, rounds, at);
		}
	}

	@Override
	public void loopHasRounds(String run, String loop, CurrentRounds rounds, int number) {
		if (!hasEnded()) {
			reports.loopHasRounds(run, loop, rounds, number);
		}
	}

	@Override
	public void roundEnded(String run, String loop, CurrentRounds rounds) {
		if (!hasEnded()) {
			reports.roundEnded(run, loop, rounds);
		}
	}

	@Override
	public void nodeEnded(NodeEndReport end, @Nullable Instant at) {
		if (!hasEnded()) {
			reports.nodeEnded(end, at);
		}
	}

	@Override
	public void runEnded(RunEndReport end) {
		if (!takeTheEnd()) {
			return;
		}
		try {
			// The next process continues the run, so it gets no end now.
			if (!stop.leavesTheRunOpen()) {
				reports.runEnded(end);
			}
		}
		finally {
			lastReport.countDown();
		}
	}

}
