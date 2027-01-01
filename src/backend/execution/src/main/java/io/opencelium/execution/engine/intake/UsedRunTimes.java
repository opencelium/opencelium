package io.opencelium.execution.engine.intake;

import java.time.Duration;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import io.opencelium.execution.engine.flow.LongestRunTime;
import io.opencelium.execution.engine.shared.InternalErrors;
import io.opencelium.execution.state.WorkingFile;

/// Writes the used run time of the open runs into the working file now and then, so that a run that continues in a later
/// process does not get its full longest run time again. 1 thread for all runs.
@Component
public final class UsedRunTimes implements AutoCloseable {

	private static final Log LOG = LogFactory.getLog(UsedRunTimes.class);

	private static final Duration TIME_BETWEEN_2_WRITES = Duration.ofSeconds(30);

	/// In real time, because nothing wakes a thread when the clock of the engine reaches a time.
	private static final Duration TIME_BETWEEN_2_LOOKS = Duration.ofSeconds(1);

	private final ScheduledExecutorService timer;

	@Autowired
	public UsedRunTimes() {
		this(defaultTimer());
	}

	public UsedRunTimes(ScheduledExecutorService timer) {
		this.timer = timer;
	}

	private static ScheduledExecutorService defaultTimer() {
		ScheduledThreadPoolExecutor timer = new ScheduledThreadPoolExecutor(1,
				Thread.ofPlatform().name("used-run-time").daemon().factory());
		timer.setRemoveOnCancelPolicy(true);
		timer.setKeepAliveTime(1, TimeUnit.MINUTES);
		timer.allowCoreThreadTimeOut(true);
		return timer;
	}

	/// The caller cancels the result at the end of the run.
	Future<?> keepWriting(String run, LongestRunTime time, WorkingFile workingFile) {
		long look = TIME_BETWEEN_2_LOOKS.toMillis();
		return timer.scheduleWithFixedDelay(new Writes(run, time, workingFile), look, look, TimeUnit.MILLISECONDS);
	}

	@Override
	public void close() {
		timer.shutdownNow();
	}

	/// Only the 1 thread of the timer runs it, so its fields need no lock.
	private static final class Writes implements Runnable {

		private final String run;

		private final LongestRunTime time;

		private final WorkingFile workingFile;

		private Duration written;

		private boolean failed;

		private Writes(String run, LongestRunTime time, WorkingFile workingFile) {
			this.run = run;
			this.time = time;
			this.workingFile = workingFile;
			this.written = time.used();
		}

		/// Catches each failure, because the timer starts no further look after a look with an exception.
		@Override
		public void run() {
			try {
				Duration used = time.used();
				if (used.minus(written).compareTo(TIME_BETWEEN_2_WRITES) >= 0) {
					// First, so that a write that fails comes again only after the same time.
					written = used;
					workingFile.saveUsedRunTime(run, used);
				}
			}
			catch (RuntimeException | Error failure) {
				if (!failed) {
					failed = true;
					LOG.error("The engine could not write the used run time of the run " + run + ". After a restart, the"
							+ " run can take longer than its longest run time." + InternalErrors.linesOf(failure));
				}
			}
		}

	}

}
