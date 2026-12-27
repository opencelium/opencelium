package io.opencelium.core.dispatch.queue;

import java.time.Duration;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.SmartLifecycle;
import org.springframework.context.event.EventListener;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.config.DeploymentMode;
import io.opencelium.core.dispatch.job.RunJobs;
import io.opencelium.core.dispatch.shared.RunLifecyclePhases;
import io.opencelium.core.monitoring.WaitingRun;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.execution.engine.shared.InternalErrors;

/**
 * Gives the waiting runs their turns while this process has a free place, and the run that waits longest comes first. The
 * run records in the database are the queue. So the waiting runs stay after the end of core, and each core instance can give
 * them a turn. The write of the turn decides which instance gets a run. A run that must wait for its own workflow uses no
 * place, and the {@link SecondStartRule} leaves it out, so it does not stop the runs after it.
 * <p>
 * 1 thread looks into the queue: after a start through this process, after the end of a run and after a turn. It also looks at
 * a short interval, because nothing tells it about a changed number of places and about the runs of another core instance.
 * Each turn has a thread of its own and lasts until the transport took the job message. Only {@value #TURNS} turns are open at
 * the same time, because a turn holds the full workflow and the job message in memory.
 * <p>
 * A place comes back 1 time for each run that took one: with the report of the engine, or here when no engine has the run. When
 * no engine can get a job message, a run needs no place, because it fails at its turn.
 * <p>
 * The first look comes when the application is ready. A start of core that fails before, for example because its port is in
 * use, ends the process and each open run in it. So the waiting runs still wait after such a start.
 * <p>
 * Each look and each turn has the tenant of the runs and nobody logged in. The application log has a line for the first look
 * at a tenant that fails, and the next line only for a failure after a look without one.
 */
final class RunQueue implements SmartLifecycle {

	private static final Log log = LogFactory.getLog(RunQueue.class);

	private static final int TURNS = 2;

	/**
	 * A run gets a place that is free in another core instance 5 seconds later or earlier. The interval is shorter, because
	 * the look and the turn need some of this time.
	 */
	private static final Duration LONGEST_TIME_BETWEEN_2_LOOKS = Duration.ofSeconds(4);

	/** The turn of a run needs far less time, except when the database does not answer. */
	private static final Duration LONGEST_WAIT_AT_THE_END = Duration.ofSeconds(10);

	private final SecondStartRule rule;

	private final RunJobs jobs;

	private final RunPlaces places;

	private final RunTurn turn;

	private final QueueSignal signal;

	private final TenantRunner tenantRunner;

	private final ThreadFactory threads;

	/** The self-host tenant from the start on, and in the cloud mode each tenant with a start through this process. */
	private final Set<TenantId> tenants = ConcurrentHashMap.newKeySet();

	private final Semaphore freeTurns = new Semaphore(TURNS);

	/** Each turn that did not end. The database can still show its run as one without a turn. */
	private final Set<Turn> openTurns = ConcurrentHashMap.newKeySet();

	/** From the start of the Spring context to its stop. No run gets a turn before the application is ready. */
	private volatile boolean running;

	/**
	 * The database did not take a turn. The queue then ends its look, because the run is still the oldest one, and each next
	 * try would fail too, without a pause between them.
	 */
	private volatile boolean pausing;

	/** Each tenant whose last look failed. */
	private final Set<TenantId> failing = ConcurrentHashMap.newKeySet();

	/** @param threads makes the thread of the looks and the thread of each turn; it must not keep the JVM alive */
	RunQueue(SecondStartRule rule, RunJobs jobs, RunPlaces places, RunTurn turn, QueueSignal signal,
			TenantRunner tenantRunner, DeploymentMode mode, ThreadFactory threads) {
		this.rule = rule;
		this.jobs = jobs;
		this.places = places;
		this.turn = turn;
		this.signal = signal;
		this.tenantRunner = tenantRunner;
		this.threads = threads;
		if (mode == DeploymentMode.SELF_HOST) {
			tenants.add(TenantId.SELF_HOST);
		}
	}

	/**
	 * @param runQueues the tenants with waiting runs, of all core instances
	 * @param threads   makes the thread of the looks and the thread of each turn; it must not keep the JVM alive
	 */
	RunQueue(RunQueuesRepository runQueues, SecondStartRule rule, RunJobs jobs, RunPlaces places, RunTurn turn,
			QueueSignal signal, TenantRunner tenantRunner, ThreadFactory threads) {
		throw new UnsupportedOperationException("not implemented");
	}

	/**
	 * Looks into the queue at once, because a new run waits there. The call returns before the look. After the end of the
	 * queue it has no effect: the run then waits for another core instance or for the next start of core.
	 *
	 * @param tenant the tenant of the new run
	 */
	void lookForTheRunsOf(TenantId tenant) {
		tenants.add(tenant);
		signal.give();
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

	/** The end of this thread would hold each waiting run until the next start of core, so no failure comes out of a look. */
	private void look() {
		try {
			giveTurns();
		}
		catch (RuntimeException | Error _) {
			// The failure of a tenant has its line in the log. Only the write of this line can fail here, without memory for it.
		}
	}

	/** 1 tenant after the other gets 1 turn, until no tenant can get one. */
	private void giveTurns() {
		pausing = false;
		boolean given;
		do {
			given = false;
			for (TenantId tenant : tenants) {
				given |= giveATurnTo(tenant);
			}
		}
		while (given);
	}

	/**
	 * Gives the run of the tenant that waits longest its turn. A failure is no reason to leave out the next tenant.
	 *
	 * @return {@code true} when a run of the tenant is in its turn now, so another one possibly can get a turn too
	 */
	private boolean giveATurnTo(TenantId tenant) {
		if (!running || pausing || freeTurns.availablePermits() == 0) {
			return false;
		}
		AtomicBoolean given = new AtomicBoolean();
		try {
			tenantRunner.run(tenant, () -> given.set(lookFor(tenant)));
		}
		catch (RuntimeException | Error failure) {
			logTheFirst(tenant, failure);
		}
		return given.get();
	}

	/** Logs a failure here, inside the task of the tenant, so that the log line names the tenant. */
	private boolean lookFor(TenantId tenant) {
		try {
			boolean given = giveTheOldestItsTurn(tenant);
			failing.remove(tenant);
			return given;
		}
		catch (RuntimeException | Error failure) {
			logTheFirst(tenant, failure);
			return false;
		}
	}

	private boolean giveTheOldestItsTurn(TenantId tenant) {
		boolean needsAPlace = jobs.reachesAnEngine();
		if (needsAPlace && !places.isOneFree()) {
			return false;
		}
		Optional<WaitingRun> oldest = rule.findNext(inTheirTurn(tenant));
		return oldest.isPresent() && startTheTurn(new Turn(tenant, oldest.get()), needsAPlace);
	}

	/** Only the runs of this tenant, because a look at a tenant uses no data of another one. */
	private Set<WaitingRun> inTheirTurn(TenantId tenant) {
		return openTurns.stream()
			.filter(open -> open.tenant.equals(tenant))
			.map(open -> open.waiting)
			.collect(Collectors.toUnmodifiableSet());
	}

	/**
	 * Takes what the turn needs, and starts it. The free turn comes last, after each question to the database: the end of core
	 * waits for each turn, but not for a look into a database that does not answer.
	 *
	 * @return {@code false} when an admin made the number of places smaller or the queue ended in the meantime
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

	/**
	 * The database can fail at each look for a long time, so only the first failure gets a line in the log. At the end of core,
	 * a look can fail because the connections are closed. This is no error.
	 */
	private void logTheFirst(TenantId tenant, Throwable failure) {
		if (running && failing.add(tenant)) {
			log.error("A look into the run queue failed, so no waiting run starts. Core tries it again at a short interval."
					+ InternalErrors.linesOf(failure));
		}
	}

	/** Gives no turn yet, because a later step of the start of core can fail. */
	@Override
	public void start() {
		running = true;
	}

	/** Gives the turns from now on. After the end of the queue, the call does nothing. */
	@EventListener(ApplicationReadyEvent.class)
	void giveTheTurnsOfAReadyApplication() {
		if (running) {
			threads.newThread(this::lookUntilTheEnd).start();
		}
	}

	/**
	 * Gives no new turn, and waits for the runs in their turn. So the engine gets each of them before it ends its open runs,
	 * or the run record has the failure. The wait has a limit: a database without an answer must not hold the end of core. A
	 * run that needs longer gets no more signs of life after the end of the process, so a read shows it as failed then.
	 */
	@Override
	public void stop() {
		running = false;
		signal.give();
		try {
			if (!freeTurns.tryAcquire(TURNS, LONGEST_WAIT_AT_THE_END.toSeconds(), TimeUnit.SECONDS)) {
				log.warn("Core ends while a run is in its turn. This run is failed some minutes later.");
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

	/** The work of the thread of 1 turn. Whatever happens in it, the end gives back what the turn used. */
	private final class Turn implements Runnable {

		private final TenantId tenant;

		private final WaitingRun waiting;

		private final String run;

		/** The value for a thread that ends without a result. */
		private TurnResult result = TurnResult.NOT_WRITTEN;

		Turn(TenantId tenant, WaitingRun waiting) {
			this.tenant = tenant;
			this.waiting = waiting;
			this.run = waiting.run();
		}

		/** Catches each failure, because the thread would write the text of an exception, which can hold a value of the run. */
		@Override
		public void run() {
			try {
				tenantRunner.run(tenant, () -> result = turn.give(waiting));
			}
			catch (RuntimeException | Error failure) {
				log.error("The turn of the run " + run + " failed." + InternalErrors.linesOf(failure));
			}
			finally {
				end();
			}
		}

		/** A switch expression, so that a new result does not compile before it has its own rule. */
		private void end() {
			boolean nextLookAtOnce = switch (result) {
				case GIVEN_TO_THE_ENGINE -> true;
				case WITHOUT_AN_ENGINE -> {
					places.giveBack(run);
					yield true;
				}
				case WORKFLOW_RESERVED -> {
					// A refused turn gives no signal, so no 2 refused turns can follow each other without a pause.
					places.giveBack(run);
					yield false;
				}
				case NOT_WRITTEN -> {
					// The pause comes first: a look at this moment must not find the run again.
					pausing = true;
					places.giveBack(run);
					yield false;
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
