package io.opencelium.execution.engine.intake;

import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import io.opencelium.common.transport.NodeEndReport;
import io.opencelium.common.transport.ReportedError;
import io.opencelium.common.transport.RunEndReport;
import io.opencelium.common.transport.RunReports;
import io.opencelium.execution.engine.ProcessStopReason;
import io.opencelium.execution.engine.flow.FlowEnd;
import io.opencelium.execution.engine.flow.StopSign;
import io.opencelium.execution.engine.shared.InternalErrors;
import io.opencelium.execution.secrets.RunKey;

/**
 * 1 run that the intake accepted, until its end. All reports of the run go through this object to the application, so it
 * gives the run 1 end at the most, also when 2 threads end the run at the same moment:
 * <ul>
 * <li>The usual end is the report from the thread of the run.</li>
 * <li>At the end of its process, a run cannot wait for an open request or for its thread for all time. The thread that waits
 * for the run then ends it, and each later report from the threads of the run stops here.</li>
 * </ul>
 * Each of them gives an end to the application, also for a run whose flow never starts: nothing else tells the application
 * that such a run is over.
 */
final class OpenRun implements RunReports {

	/**
	 * The time between 2 looks at the clock, in real time. Nothing wakes a thread when an injected clock comes to a time, so
	 * the wait looks at the clock again and again.
	 */
	private static final Duration TIME_BETWEEN_2_LOOKS = Duration.ofMillis(20);

	private final StopSign stop = new StopSign();

	private final RunReports reports;

	/** The key of the run. The intake sets it before another thread can find this object. */
	private RunKey key;

	/** The alias of each node, for an end before the flow. The intake sets it before another thread can find this object. */
	private List<String> nodes = List.of();

	/** Open until the application has the last report of the run, or until the thread of the run is over. */
	private final CountDownLatch lastReport = new CountDownLatch(1);

	/** Guarded by this object. */
	private boolean flowStarted;

	/** 1 thread has the right to report the end, and no other report goes out. Guarded by this object. */
	private boolean ended;

	/** @param reports gets each report of the run until its end */
	OpenRun(RunReports reports) {
		this.reports = reports;
	}

	/**
	 * Takes the key of the run, before the intake keeps the run. The thread of the run closes the key at its end. This object
	 * closes it only when it ends the run without this thread.
	 */
	void setKey(RunKey key) {
		this.key = key;
	}

	/** Takes the alias of each node of the workflow, before the intake keeps the run. */
	void setNodes(List<String> nodes) {
		this.nodes = nodes;
	}

	/** @return the stop sign of the run, which an OpenCelium user can set at each time */
	StopSign stopSign() {
		return stop;
	}

	/**
	 * Stops the run for a reason of its process. A run whose flow did not start sends nothing then. A second call changes
	 * nothing.
	 *
	 * @return {@code true} when the application does not have the report of the end yet, and the run will give it
	 */
	boolean stopByProcess(ProcessStopReason reason) {
		stop.stopByProcess(reason);
		return !isOver();
	}

	/**
	 * Returns when the application has the report of the end. At the limit, this call ends a run that is still open: a node
	 * with an open request then has no result. After the limit, it does not wait before that, because the caller ends the open
	 * runs 1 after the other, and there can be some thousand. An interrupt of the current thread has the effect of the limit,
	 * and the thread keeps its interrupt flag.
	 *
	 * @param run   the run ID
	 * @param limit the end of the wait, as a time of the clock
	 */
	void awaitTheEnd(String run, InstantSource clock, Instant limit) {
		boolean interrupted = false;
		while (!isOver()) {
			if (interrupted || !clock.instant().isBefore(limit)) {
				endNow(run);
			}
			// No wait for a run that is over. But the thread of the run can give the report of the end at this moment.
			interrupted |= waitWasInterrupted();
		}
		if (interrupted) {
			Thread.currentThread().interrupt();
		}
	}

	/** @return {@code true} when no report of the run comes any more, also none that another thread gives now */
	private boolean isOver() {
		return lastReport.getCount() == 0;
	}

	/** Waits for the last report, but only until the next look at the clock. */
	private boolean waitWasInterrupted() {
		try {
			lastReport.await(TIME_BETWEEN_2_LOOKS.toNanos(), TimeUnit.NANOSECONDS);
			return false;
		}
		catch (InterruptedException interrupted) {
			return true;
		}
	}

	/**
	 * Ends the run, except when its own thread already reports the end. A run whose flow did not start gets the alias of each
	 * node in the report, because it has no other one. A failure of the report must not hold the end of the other runs.
	 * <p>
	 * The end closes the key of the run in each case, because the thread of the run can wait for its request for a long time.
	 * No later work of this thread needs a secret of the run.
	 */
	private void endNow(String run) {
		List<String> nodesWithoutAStart;
		synchronized (this) {
			nodesWithoutAStart = flowStarted ? List.of() : nodes;
			if (!takeTheEnd()) {
				return;
			}
		}
		try {
			FlowEnd end = stop.endWithOpenNodes();
			reports.runEnded(new RunEndReport(run, end.state(), end.errors(), nodesWithoutAStart));
		}
		catch (RuntimeException | Error failure) {
			InternalErrors.ofRun(run, failure);
		}
		finally {
			key.close();
			lastReport.countDown();
		}
	}

	/**
	 * Ends a run whose flow never starts, on the thread of the run. This report of the end is the only one of the run, so it
	 * has the alias of each node.
	 *
	 * @param run    the run ID
	 * @param errors the errors that the engine found before the flow; empty for a run with only a stop
	 */
	void endBeforeTheFlow(String run, List<ReportedError> errors) {
		FlowEnd end = stop.endBeforeTheFlow(errors);
		runEnded(new RunEndReport(run, end.state(), end.errors(), nodes));
	}

	/**
	 * The thread of the run ended or never started. Only a run whose report of the end failed, or whose thread never started,
	 * is still open here, and it gives no report after this call.
	 */
	void close() {
		if (takeTheEnd()) {
			lastReport.countDown();
		}
	}

	/** @return {@code true} for the first call: only this caller can report the end */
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

	/**
	 * The flow starts with this report. This object keeps its lock during the report, so that the end of the process never
	 * ends the run at the same time.
	 */
	@Override
	public synchronized void runStarted(String run, List<String> nodes) {
		if (!ended) {
			flowStarted = true;
			reports.runStarted(run, nodes);
		}
	}

	@Override
	public void nodeStarted(String run, String alias) {
		if (!hasEnded()) {
			reports.nodeStarted(run, alias);
		}
	}

	@Override
	public void nodeEnded(NodeEndReport end) {
		if (!hasEnded()) {
			reports.nodeEnded(end);
		}
	}

	@Override
	public void runEnded(RunEndReport end) {
		if (!takeTheEnd()) {
			return;
		}
		try {
			reports.runEnded(end);
		}
		finally {
			lastReport.countDown();
		}
	}

}
