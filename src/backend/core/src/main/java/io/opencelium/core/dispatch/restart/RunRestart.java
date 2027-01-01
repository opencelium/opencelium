package io.opencelium.core.dispatch.restart;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.SmartLifecycle;
import org.springframework.context.event.EventListener;
import org.springframework.core.annotation.Order;
import org.springframework.data.mapping.MappingException;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.dispatch.queue.RunPlaces;
import io.opencelium.core.dispatch.shared.RunLifecyclePhases;
import io.opencelium.core.monitoring.RunService;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.execution.engine.SavedRun;
import io.opencelium.execution.engine.SavedRunAnswer;
import io.opencelium.execution.engine.intake.RunIntake;
import io.opencelium.execution.engine.shared.InternalErrors;

/// Gives the engine the answer for each run that an earlier process saved, when this one is ready. A run waits while the
/// database does not answer: only its run record tells if an OpenCelium user stopped it.
final class RunRestart implements SmartLifecycle {

	private static final Log log = LogFactory.getLog(RunRestart.class);

	private static final Duration TIME_BETWEEN_2_TRIES = Duration.ofSeconds(1);

	private final RunIntake engine;

	private final RunService runs;

	private final RunPlaces places;

	private final TenantRunner tenantRunner;

	private final ThreadFactory threads;

	private final CountDownLatch end = new CountDownLatch(1);

	private boolean running;

	RunRestart(RunIntake engine, RunService runs, RunPlaces places, TenantRunner tenantRunner, ThreadFactory threads) {
		this.engine = engine;
		this.runs = runs;
		this.places = places;
		this.tenantRunner = tenantRunner;
		this.threads = threads;
	}

	/// Not before the application is ready: a start that fails would lose each request of a run. Before the run queue,
	/// so that each saved run has its place before the first turn.
	@EventListener(ApplicationReadyEvent.class)
	@Order(0)
	void answerTheSavedRuns() {
		if (isRunning()) {
			Map<TenantId, List<SavedRun>> byTenant = engine.savedRuns()
				.stream()
				.collect(Collectors.groupingBy(SavedRun::tenant));
			byTenant.values().forEach(saved -> saved.forEach(run -> places.takeForASavedRun(run.run())));
			// 1 thread for each tenant, so that a database that does not answer holds only the runs of its tenant.
			byTenant.forEach((tenant, saved) -> threads.newThread(() -> answerEach(tenant, saved)).start());
		}
	}

	private void answerEach(TenantId tenant, List<SavedRun> saved) {
		List<SavedRun> waiting = new ArrayList<>(saved);
		Set<String> failed = new HashSet<>();
		try {
			do {
				waiting.removeIf(run -> isDone(tenant, run, failed));
			}
			while (!waiting.isEmpty() && !end.await(TIME_BETWEEN_2_TRIES.toMillis(), TimeUnit.MILLISECONDS));
		}
		catch (InterruptedException _) {
			Thread.currentThread().interrupt();
		}
	}

	/// {@code false} when the run needs a later try.
	private boolean isDone(TenantId tenant, SavedRun saved, Set<String> failed) {
		AtomicBoolean done = new AtomicBoolean();
		try {
			tenantRunner.run(tenant, () -> done.set(answer(saved)));
		}
		catch (MappingException _) {
			log.error("The run record of the run " + saved.run() + " is damaged, so core does not continue the run. The"
					+ " engine keeps its data.");
			places.giveBack(saved.run());
			return true;
		}
		catch (RuntimeException | Error failure) {
			if (failed.add(saved.run())) {
				log.error("Core could not continue or end the saved run " + saved.run() + ". It tries it again."
						+ InternalErrors.linesOf(failure));
			}
		}
		return done.get();
	}

	private boolean answer(SavedRun saved) {
		Optional<SavedRunAnswer> answer = runs.answerForASavedRun(saved.run(), saved.restarts(), saved.longestDowntimeEnd());
		answer.ifPresent(given -> giveTheEngine(saved.run(), given));
		return answer.isPresent();
	}

	/// With the lock of the end: the engine must get no run after core began to stop its runs.
	private synchronized void giveTheEngine(String run, SavedRunAnswer answer) {
		if (!running) {
			return;
		}
		engine.answer(run, answer);
		if (answer instanceof SavedRunAnswer.Delete) {
			places.giveBack(run);
		}
	}

	@Override
	public synchronized void start() {
		running = true;
	}

	@Override
	public synchronized void stop() {
		running = false;
		end.countDown();
	}

	@Override
	public synchronized boolean isRunning() {
		return running;
	}

	/// A Spring context that pauses goes on later in the same process, and this object cannot start a second time.
	@Override
	public boolean isPauseable() {
		return false;
	}

	@Override
	public int getPhase() {
		return RunLifecyclePhases.QUEUE;
	}

}
