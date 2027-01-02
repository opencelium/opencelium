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
import java.util.function.BooleanSupplier;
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
import io.opencelium.core.dispatch.queue.TenantsWithRuns;
import io.opencelium.core.dispatch.shared.RunLifecyclePhases;
import io.opencelium.core.monitoring.OpenRunRecords;
import io.opencelium.core.monitoring.RunService;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.execution.engine.SavedRun;
import io.opencelium.execution.engine.SavedRunAnswer;
import io.opencelium.execution.engine.intake.RunIntake;
import io.opencelium.execution.engine.shared.InternalErrors;

/// Gives the engine the answer for each run that an earlier process saved, and ends each open run of this process that the
/// engine did not save, when core is ready. A run waits while the database does not answer: only its run record tells if an
/// OpenCelium user stopped it.
final class RunRestart implements SmartLifecycle {

	private static final Log log = LogFactory.getLog(RunRestart.class);

	private static final Duration TIME_BETWEEN_2_TRIES = Duration.ofSeconds(1);

	private final RunIntake engine;

	private final RunService runs;

	private final OpenRunRecords records;

	private final RunPlaces places;

	private final TenantsWithRuns tenantsWithRuns;

	private final TenantRunner tenantRunner;

	private final ThreadFactory threads;

	private final CountDownLatch end = new CountDownLatch(1);

	private List<SavedRun> savedRuns = List.of();

	private boolean running;

	RunRestart(RunIntake engine, RunService runs, OpenRunRecords records, RunPlaces places,
			TenantsWithRuns tenantsWithRuns, TenantRunner tenantRunner, ThreadFactory threads) {
		this.engine = engine;
		this.runs = runs;
		this.records = records;
		this.places = places;
		this.tenantsWithRuns = tenantsWithRuns;
		this.tenantRunner = tenantRunner;
		this.threads = threads;
	}

	/// Not before the application is ready: a start that fails would lose each request of a run. Before the run queue,
	/// so that each saved run has its place before the first turn.
	@EventListener(ApplicationReadyEvent.class)
	@Order(0)
	void answerTheSavedRuns() {
		if (isRunning()) {
			Map<TenantId, List<SavedRun>> byTenant = savedRuns.stream()
				.collect(Collectors.groupingBy(SavedRun::tenant));
			byTenant.values().forEach(saved -> saved.forEach(run -> places.takeForASavedRun(run.run())));
			// 1 thread for each tenant, so that a database that does not answer holds only the runs of its tenant.
			byTenant.forEach((tenant, saved) -> threads.newThread(() -> answerEach(tenant, saved)).start());
			Set<String> saved = idsOf(savedRuns);
			threads.newThread(() -> endTheRunsWithoutSavedData(saved)).start();
		}
	}

	private static Set<String> idsOf(List<SavedRun> saved) {
		return saved.stream().map(SavedRun::run).collect(Collectors.toUnmodifiableSet());
	}

	private void answerEach(TenantId tenant, List<SavedRun> saved) {
		List<SavedRun> waiting = new ArrayList<>(saved);
		Set<String> failed = new HashSet<>();
		tryUntilDone(() -> {
			waiting.removeIf(run -> isDone(tenant, run, failed));
			return waiting.isEmpty();
		});
	}

	/// The list of the run queue has each tenant with an open run, also one without a saved run.
	private void endTheRunsWithoutSavedData(Set<String> saved) {
		AtomicBoolean logged = new AtomicBoolean();
		tryUntilDone(() -> {
			try {
				tenantsWithRuns.find()
					.forEach(tenant -> threads.newThread(() -> endTheRunsOf(tenant, saved)).start());
				return true;
			}
			catch (RuntimeException | Error failure) {
				logTheFirst(logged, failure);
				return false;
			}
		});
	}

	private void endTheRunsOf(TenantId tenant, Set<String> saved) {
		AtomicBoolean logged = new AtomicBoolean();
		AtomicBoolean done = new AtomicBoolean();
		tryUntilDone(() -> {
			try {
				tenantRunner.run(tenant, () -> done.set(runs.endRunsWithoutSavedData(saved)));
			}
			catch (RuntimeException | Error failure) {
				logTheFirst(logged, failure);
			}
			return done.get();
		});
	}

	private void logTheFirst(AtomicBoolean logged, Throwable failure) {
		if (logged.compareAndSet(false, true)) {
			logUntilTheEnd("Core could not end the open runs that the engine did not save. It tries it again.", failure);
		}
	}

	/// At the end of core, a query fails because its connection is closed. There is no later try then: the next process
	/// does the work.
	private void logUntilTheEnd(String message, Throwable failure) {
		if (end.getCount() > 0) {
			log.error(message + InternalErrors.linesOf(failure));
		}
	}

	private void tryUntilDone(BooleanSupplier isDone) {
		try {
			boolean done = isDone.getAsBoolean();
			while (!done && !end.await(TIME_BETWEEN_2_TRIES.toMillis(), TimeUnit.MILLISECONDS)) {
				done = isDone.getAsBoolean();
			}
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
			runs.forgetSavedRun(saved.run());
			places.giveBack(saved.run());
			return true;
		}
		catch (RuntimeException | Error failure) {
			if (failed.add(saved.run())) {
				logUntilTheEnd("Core could not continue or end the saved run " + saved.run() + ". It tries it again.",
						failure);
			}
		}
		return done.get();
	}

	private boolean answer(SavedRun saved) {
		Optional<SavedRunAnswer> answer = runs.answerForASavedRun(saved.run(), saved.restarts(),
				saved.longestDowntimeEnd(), saved.reason());
		answer.ifPresent(given -> {
			try {
				giveTheEngine(saved.run(), given);
			}
			catch (RuntimeException failure) {
				if (given instanceof SavedRunAnswer.End) {
					endWithoutTheEngine(saved.run());
				}
				throw failure;
			}
		});
		return answer.isPresent();
	}

	/// A failure of the engine can come again with each try, and then no try gives the end. The next try finds the end in
	/// the run record and deletes the data. An error, for example no memory, only gives a later try.
	private void endWithoutTheEngine(String run) {
		records.forget(run);
		runs.endSavedRunWithoutTheEngine(run);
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

	/// The saved runs are known before the web server starts: from then on, a request can make core write the calculated
	/// end of a run, and only the engine has the states of the nodes of a saved run.
	@Override
	public synchronized void start() {
		savedRuns = engine.savedRuns();
		runs.keepSavedRuns(idsOf(savedRuns));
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
