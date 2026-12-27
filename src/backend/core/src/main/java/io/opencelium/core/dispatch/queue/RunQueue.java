package io.opencelium.core.dispatch.queue;

import java.time.Duration;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.dispatch.shared.RunLifecyclePhases;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.execution.engine.shared.InternalErrors;

/**
 * Gives the runs that this process started their turns, in the sequence of their starts. A turn lasts until the transport
 * took the job message, and only {@value #DISPATCHES} turns are open at the same time: a turn holds the full workflow and
 * the job message in memory, and many starts can come together. A run that waits for its turn is only a run ID with its
 * tenant here.
 * <p>
 * No start waits for a turn. Each turn has the tenant of its run and nobody logged in.
 */
@Component
final class RunQueue implements SmartLifecycle {

	private static final Log log = LogFactory.getLog(RunQueue.class);

	private static final int DISPATCHES = 2;

	/** The turn of a run needs far less time, except when the database does not answer. */
	private static final Duration LONGEST_WAIT_AT_THE_END = Duration.ofSeconds(10);

	private final RunTurn turn;

	private final TenantRunner tenantRunner;

	/**
	 * It keeps its threads, and {@link #start} makes them, so that no start of a run needs a new one. After its end, it
	 * ignores a run: the run record waits until the latest start time then.
	 */
	private final ThreadPoolExecutor dispatches = new ThreadPoolExecutor(DISPATCHES, DISPATCHES, 0, TimeUnit.SECONDS,
			new LinkedBlockingQueue<>(),
			Thread.ofVirtual().name("run-turn-", 0).inheritInheritableThreadLocals(false).factory(),
			new ThreadPoolExecutor.DiscardPolicy());

	/** Spring stops this object only when it started. Without a start, no run gets a turn. */
	private volatile boolean running;

	RunQueue(RunTurn turn, TenantRunner tenantRunner) {
		this.turn = turn;
		this.tenantRunner = tenantRunner;
	}

	/**
	 * Adds a run to the end of the queue, and returns at once.
	 *
	 * @param tenant the tenant of the run record
	 * @param run    the run ID of a run that waits for its turn
	 */
	void add(TenantId tenant, String run) {
		dispatches.execute(() -> giveTheTurn(tenant, run));
	}

	/** Catches each failure, because the thread would write the text of an exception, which can hold a value of the run. */
	private void giveTheTurn(TenantId tenant, String run) {
		if (!running) {
			return;
		}
		try {
			tenantRunner.run(tenant, () -> turn.give(run));
		}
		catch (RuntimeException | Error failure) {
			log.error("The turn of the run " + run + " failed." + InternalErrors.linesOf(failure));
		}
	}

	@Override
	public void start() {
		running = true;
		dispatches.prestartAllCoreThreads();
	}

	/**
	 * Gives no new turn, and waits for the runs in their turn. So the engine gets each of them before it ends its open runs,
	 * or the run record has the failure. The wait has a limit: a database without an answer must not hold the end of core. A
	 * run that needs longer gets no more signs of life after the end of the process, so a read shows it as failed then.
	 */
	@Override
	public void stop() {
		running = false;
		dispatches.shutdown();
		try {
			if (!dispatches.awaitTermination(LONGEST_WAIT_AT_THE_END.toSeconds(), TimeUnit.SECONDS)) {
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

}
