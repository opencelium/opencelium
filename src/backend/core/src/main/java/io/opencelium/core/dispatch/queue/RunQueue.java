package io.opencelium.core.dispatch.queue;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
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

import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.dispatch.job.RunJobs;
import io.opencelium.core.dispatch.shared.RunLifecyclePhases;
import io.opencelium.core.monitoring.WaitingRun;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.execution.engine.shared.InternalErrors;

final class RunQueue implements SmartLifecycle {

	private static final Log log = LogFactory.getLog(RunQueue.class);

	/** A turn holds the full workflow and the job message in memory. */
	private static final int TURNS = 2;

	/**
	 * No signal comes for a run of another core instance or for a changed number of places. Such a run must get a free
	 * place in 5 seconds, and the look and the turn need some of this time.
	 */
	private static final Duration LONGEST_TIME_BETWEEN_2_LOOKS = Duration.ofSeconds(4);

	private static final Duration LONGEST_WAIT_AT_THE_END = Duration.ofSeconds(10);

	private final RunQueuesRepository runQueues;

	private final SecondStartRule rule;

	private final RunJobs jobs;

	private final RunPlaces places;

	private final BooleanSupplier engineCanWrite;

	private final RunTurn turn;

	private final QueueSignal signal;

	private final TenantRunner tenantRunner;

	private final ThreadFactory threads;

	private final Semaphore freeTurns = new Semaphore(TURNS);

	/** The database can still show the run of an open turn as one without a turn. */
	private final Set<Turn> openTurns = ConcurrentHashMap.newKeySet();

	private volatile boolean running;

	/**
	 * A place can come back during a look, but the later tenants of this look must not get it, because they wait for a
	 * shorter time. Only the thread of the looks uses this field.
	 */
	private boolean withoutAPlace;

	/**
	 * The end of the pause of each tenant whose database did not take a turn, as a time of {@link System#nanoTime()}.
	 * The run is still the oldest one of the tenant, and the turns of the other tenants can wake the queue again and
	 * again, so without a pause, each look would try it again at once.
	 */
	private final Map<TenantId, Long> pauses = new ConcurrentHashMap<>();

	private final Set<String> failing = ConcurrentHashMap.newKeySet();

	RunQueue(RunQueuesRepository runQueues, SecondStartRule rule, RunJobs jobs, RunPlaces places,
			BooleanSupplier engineCanWrite, RunTurn turn, QueueSignal signal, TenantRunner tenantRunner,
			ThreadFactory threads) {
		this.runQueues = runQueues;
		this.rule = rule;
		this.jobs = jobs;
		this.places = places;
		this.engineCanWrite = engineCanWrite;
		this.turn = turn;
		this.signal = signal;
		this.tenantRunner = tenantRunner;
		this.threads = threads;
	}

	RunQueue(RunQueuesRepository runQueues, SecondStartRule rule, RunJobs jobs, RunPlaces places, Places onTheWorkers,
			BooleanSupplier engineCanWrite, RunTurn turn, QueueSignal signal, TenantRunner tenantRunner,
			ThreadFactory threads) {
		this(runQueues, rule, jobs, places, engineCanWrite, turn, signal, tenantRunner, threads);
	}

	private void lookUntilTheEnd() {
		try {
			while (running) {
				look();
				signal.await(LONGEST_TIME_BETWEEN_2_LOOKS);
			}
		}
		catch (InterruptedException _) {
			Thread.currentThread().interrupt();
		}
	}

	private void look() {
		try {
			giveTurns();
		}
		catch (RuntimeException | Error _) {
			// The end of this thread would hold each waiting run. The calls inside log their own failures.
		}
	}

	/**
	 * A known limit: 1 thread looks at all tenants, so a database of 1 tenant that does not answer holds the turns of
	 * the others until the database driver gives up.
	 */
	private void giveTurns() {
		pauses.values().removeIf(end -> System.nanoTime() - end >= 0);
		withoutAPlace = false;
		TenantSequence tenants = new TenantSequence(findTheTenants());
		Optional<RunQueueDocument> next = tenants.next();
		while (next.isPresent() && running && freeTurns.availablePermits() > 0) {
			RunQueueDocument tenant = next.get();
			if (giveATurnTo(tenant)) {
				tenants.putLast(tenant);
			}
			else {
				tenants.leaveOut(tenant);
			}
			next = tenants.next();
		}
	}

	private List<RunQueueDocument> findTheTenants() {
		String installation = TenantId.SYSTEM.value();
		try {
			List<RunQueueDocument> found = runQueues.findAll();
			failing.remove(installation);
			return found;
		}
		catch (RuntimeException | Error failure) {
			logTheFirst(installation, failure);
			return List.of();
		}
	}

	private boolean giveATurnTo(RunQueueDocument entry) {
		AtomicBoolean given = new AtomicBoolean();
		try {
			TenantId tenant = TenantId.of(entry.tenantId());
			if (!pauses.containsKey(tenant)) {
				tenantRunner.run(tenant, () -> given.set(lookFor(tenant, entry)));
			}
		}
		catch (RuntimeException | Error failure) {
			logTheFirst(entry.tenantId(), failure);
		}
		return given.get();
	}

	/** Logs a failure here, inside the task of the tenant, so that the log line names the tenant. */
	private boolean lookFor(TenantId tenant, RunQueueDocument entry) {
		try {
			boolean given = giveTheOldestItsTurn(tenant, entry);
			failing.remove(entry.tenantId());
			return given;
		}
		catch (RuntimeException | Error failure) {
			logTheFirst(entry.tenantId(), failure);
			return false;
		}
	}

	/** The entry must be from before the search, so that its remove finds out about a start in the meantime. */
	private boolean giveTheOldestItsTurn(TenantId tenant, RunQueueDocument entry) {
		boolean needsAPlace = jobs.reachesAnEngine();
		// The engine last, because its answer needs a write into its working file.
		if (needsAPlace && (withoutAPlace || !places.isOneFree() || !engineCanWrite.getAsBoolean())) {
			withoutAPlace = true;
			return false;
		}
		Optional<WaitingRun> oldest = rule.findNext(inTheirTurn(tenant));
		if (oldest.isEmpty()) {
			if (!rule.hasAWaitingRun() && !rule.hasAnOpenRun()) {
				runQueues.remove(entry);
			}
			return false;
		}
		// Before the turn and on this thread, so that the next look already has the new sequence of the tenants.
		runQueues.keepTurn(tenant);
		return startTheTurn(new Turn(tenant, oldest.get()), needsAPlace);
	}

	private Set<WaitingRun> inTheirTurn(TenantId tenant) {
		return openTurns.stream()
			.filter(open -> open.tenant.equals(tenant))
			.map(open -> open.waiting)
			.collect(Collectors.toUnmodifiableSet());
	}

	/**
	 * The free turn comes last, after each question to the database: the end of core waits for each turn, but not for a
	 * look into a database that does not answer.
	 */
	private boolean startTheTurn(Turn next, boolean needsAPlace) {
		if (needsAPlace && !takeAPlaceFor(next.run)) {
			return false;
		}
		if (!running || !freeTurns.tryAcquire()) {
			places.giveBack(next.run);
			return false;
		}
		try {
			openTurns.add(next);
			threads.newThread(next).start();
			return true;
		}
		catch (RuntimeException | Error noThread) {
			next.end();
			throw noThread;
		}
	}

	/** Without memory, the places can keep the run and then fail. Nobody else gives such a place back. */
	private boolean takeAPlaceFor(String run) {
		try {
			return places.take(run);
		}
		catch (RuntimeException | Error failure) {
			places.giveBack(run);
			throw failure;
		}
	}

	private void logTheFirst(String tenant, Throwable failure) {
		// At the end of core, a look can fail because the connections are closed. This is no error.
		if (running && failing.add(tenant)) {
			log.error("A look into the run queue failed, so no waiting run starts. Core tries it again at a short interval."
					+ InternalErrors.linesOf(failure));
		}
	}

	/**
	 * Gives no turn yet: a later step of the start of core can fail, for example because its port is in use, and the
	 * end of the process then stops each open run in it.
	 */
	@Override
	public void start() {
		running = true;
	}

	@EventListener(ApplicationReadyEvent.class)
	void giveTheTurnsOfAReadyApplication() {
		if (running) {
			threads.newThread(this::lookUntilTheEnd).start();
		}
	}

	/**
	 * Waits for the runs in their turn, so that the engine gets each of them before it stops its open runs. The wait has
	 * a limit: a database without an answer must not hold the end of core.
	 */
	@Override
	public void stop() {
		running = false;
		signal.give();
		try {
			if (!freeTurns.tryAcquire(TURNS, LONGEST_WAIT_AT_THE_END.toSeconds(), TimeUnit.SECONDS)) {
				log.warn("Core ends while a run is in its turn. If the engine did not get this run, the next start of core"
						+ " on this data directory ends it.");
			}
		}
		catch (InterruptedException _) {
			Thread.currentThread().interrupt();
		}
	}

	@Override
	public boolean isRunning() {
		return running;
	}

	/** A Spring context that pauses goes on later in the same process, and the queue cannot start a second time. */
	@Override
	public boolean isPauseable() {
		return false;
	}

	@Override
	public int getPhase() {
		return RunLifecyclePhases.QUEUE;
	}

	private final class Turn implements Runnable {

		private final TenantId tenant;

		private final WaitingRun waiting;

		private final String run;

		private TurnResult result = TurnResult.NOT_WRITTEN;

		Turn(TenantId tenant, WaitingRun waiting) {
			this.tenant = tenant;
			this.waiting = waiting;
			this.run = waiting.run();
		}

		@Override
		public void run() {
			try {
				tenantRunner.run(tenant, () -> result = turn.give(waiting));
			}
			catch (RuntimeException | Error failure) {
				// Else the thread writes the text of the exception, which can hold a value of the run.
				log.error("The turn of the run " + run + " failed." + InternalErrors.linesOf(failure));
			}
			finally {
				end();
			}
		}

		private void end() {
			boolean nextLookAtOnce = switch (result) {
				// The report of the end gives the place back, possibly before the end of this turn.
				case GIVEN_TO_THE_ENGINE -> true;
				case WITHOUT_AN_ENGINE, TENANT_AT_ITS_LIMIT -> {
					// The next look finds no run of a tenant at its limit, so it does not give such a turn again.
					places.giveBack(run);
					yield true;
				}
				case WORKFLOW_RESERVED -> {
					// No signal, so that refused turns do not follow each other without a pause.
					places.giveBack(run);
					yield false;
				}
				case NOT_WRITTEN -> {
					// First: a look at this moment must not find the run again.
					pauses.put(tenant, System.nanoTime() + LONGEST_TIME_BETWEEN_2_LOOKS.toNanos());
					places.giveBack(run);
					yield true;
				}
			};
			openTurns.remove(this);
			freeTurns.release();
			if (nextLookAtOnce) {
				signal.give();
			}
		}

	}

}
