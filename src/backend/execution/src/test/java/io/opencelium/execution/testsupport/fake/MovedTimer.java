package io.opencelium.execution.testsupport.fake;

import java.time.Duration;
import java.util.PriorityQueue;
import java.util.Queue;
import java.util.concurrent.Delayed;
import java.util.concurrent.FutureTask;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

import org.jspecify.annotations.Nullable;

/// A timer whose time stands still until a test moves it. The tasks run on the thread of the test. As in the JDK, a repeated
/// task does not run again after an exception or after the shutdown.
public final class MovedTimer extends ScheduledThreadPoolExecutor {

	private final Queue<Task> tasks = new PriorityQueue<>();

	private Duration now = Duration.ZERO;

	public MovedTimer() {
		super(1);
	}

	/// Runs each task whose time comes, also the ones for now.
	public void moveBy(Duration length) {
		Duration end = now.plus(length);
		while (!isShutdown() && !tasks.isEmpty() && tasks.element().time.compareTo(end) <= 0) {
			Task task = tasks.remove();
			now = task.time;
			if (task.runsAgain()) {
				tasks.add(task);
			}
		}
		now = end;
	}

	/// The JDK also calls it for `execute` and `submit`.
	@Override
	public ScheduledFuture<?> schedule(Runnable task, long delay, TimeUnit unit) {
		if (isShutdown()) {
			throw new RejectedExecutionException("The timer is shut down.");
		}
		Task single = new Task(task, Duration.of(delay, unit.toChronoUnit()), null);
		tasks.add(single);
		return single;
	}

	@Override
	public ScheduledFuture<?> scheduleAtFixedRate(Runnable task, long first, long period, TimeUnit unit) {
		Task repeated = new Task(task, Duration.of(first, unit.toChronoUnit()), Duration.of(period, unit.toChronoUnit()));
		tasks.add(repeated);
		return repeated;
	}

	/// The same as with a fixed rate, because a task needs no time here.
	@Override
	public ScheduledFuture<?> scheduleWithFixedDelay(Runnable task, long first, long delay, TimeUnit unit) {
		return scheduleAtFixedRate(task, first, delay, unit);
	}

	private final class Task extends FutureTask<@Nullable Void> implements ScheduledFuture<@Nullable Void> {

		private final @Nullable Duration interval;

		private Duration time;

		Task(Runnable task, Duration first, @Nullable Duration interval) {
			super(task, null);
			this.time = now.plus(first);
			this.interval = interval;
		}

		boolean runsAgain() {
			if (interval == null) {
				run();
				return false;
			}
			time = time.plus(interval);
			return runAndReset();
		}

		@Override
		public long getDelay(TimeUnit unit) {
			return unit.convert(time.minus(now));
		}

		@Override
		public int compareTo(Delayed other) {
			return Long.compare(getDelay(TimeUnit.NANOSECONDS), other.getDelay(TimeUnit.NANOSECONDS));
		}

	}

}
