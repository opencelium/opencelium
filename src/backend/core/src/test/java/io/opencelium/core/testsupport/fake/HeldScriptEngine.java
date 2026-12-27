package io.opencelium.core.testsupport.fake;

import java.time.Duration;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import java.util.function.LongFunction;

import org.springframework.beans.factory.config.BeanPostProcessor;

import io.opencelium.execution.script.InputName;
import io.opencelium.execution.script.PreparedScript;
import io.opencelium.execution.script.RunScriptEngine;
import io.opencelium.execution.script.ScriptCheck;
import io.opencelium.execution.script.ScriptEngine;
import io.opencelium.execution.script.ScriptLimits;
import io.opencelium.execution.script.ScriptOutcome;
import io.opencelium.execution.script.ScriptPreparation;
import io.opencelium.execution.script.WaitBudget;

/**
 * Stands between the engine and the script engine of the application. While a test holds the scripts, a run that prepares its
 * scripts waits, as when other scripts use each thread of the script engine. The engine keeps the opened job message of the
 * run during this wait. The test then gives the runs a free thread with {@link #letGo}, or it ends their waits without one
 * with {@link #endTheWaits}. The check of a script at a save never waits. A test class declares the fake as a bean, in a
 * {@code static} method of a {@code @TestConfiguration}.
 */
public final class HeldScriptEngine implements BeanPostProcessor {

	/** Longer than each test, and it ends, so that a failed test does not hang. */
	private static final Duration LONGEST_HOLD = Duration.ofMinutes(1);

	private final AtomicInteger waiting = new AtomicInteger();

	/** Open while a test holds the scripts. It gives {@code true} for a free thread, and {@code false} for the end of a wait. */
	private volatile CompletableFuture<Boolean> gate = CompletableFuture.completedFuture(true);

	/** Holds each preparation of a script from now on, until {@link #letGo} or {@link #endTheWaits}. */
	public void hold() {
		gate = new CompletableFuture<>();
	}

	/** Gives each run that waits a free thread, and holds no later run. Without a hold, nothing changes. */
	public void letGo() {
		gate.complete(true);
	}

	/**
	 * Ends the wait of each run that waits, without a free thread: the script engine does this when the run used the full time
	 * that it can wait. That time ends at the latest start time of the run, so the test moves the clock there first. No later
	 * run is held.
	 */
	public void endTheWaits() {
		CompletableFuture<Boolean> held = gate;
		gate = CompletableFuture.completedFuture(true);
		held.complete(false);
	}

	/** @return the number of the runs that wait for the script engine now */
	public int waiting() {
		return waiting.get();
	}

	@Override
	public Object postProcessAfterInitialization(Object bean, String beanName) {
		if (bean instanceof RunScriptEngine ofTheRuns && bean instanceof ScriptEngine ofTheChecks) {
			return new BothEngines(ofTheRuns, ofTheChecks);
		}
		return bean;
	}

	private boolean awaitAFreeThread() {
		CompletableFuture<Boolean> current = gate;
		if (current.isDone()) {
			return current.join();
		}
		waiting.incrementAndGet();
		try {
			return current.get(LONGEST_HOLD.toSeconds(), TimeUnit.SECONDS);
		}
		catch (InterruptedException interrupted) {
			Thread.currentThread().interrupt();
			throw new IllegalStateException("The wait for the script engine was interrupted.", interrupted);
		}
		catch (ExecutionException | TimeoutException noEnd) {
			throw new IllegalStateException("The test did not end the hold of the scripts.", noEnd);
		}
		finally {
			waiting.decrementAndGet();
		}
	}

	/** 1 object with both contracts, as the script engine of the application. */
	private final class BothEngines implements RunScriptEngine, ScriptEngine {

		private final RunScriptEngine ofTheRuns;

		private final ScriptEngine ofTheChecks;

		BothEngines(RunScriptEngine ofTheRuns, ScriptEngine ofTheChecks) {
			this.ofTheRuns = ofTheRuns;
			this.ofTheChecks = ofTheChecks;
		}

		@Override
		public ScriptPreparation prepare(String code, List<InputName> inputs, ScriptLimits limits, WaitBudget wait) {
			if (awaitAFreeThread()) {
				return ofTheRuns.prepare(code, inputs, limits, wait);
			}
			wait.take(wait.remaining());
			return new ScriptPreparation.NoFreeThread();
		}

		@Override
		public ScriptOutcome run(PreparedScript script, ZoneId timeZone, LongFunction<Optional<String>> inputs) {
			return ofTheRuns.run(script, timeZone, inputs);
		}

		@Override
		public ScriptOutcome run(PreparedScript script, ZoneId timeZone, LongFunction<Optional<String>> inputs,
				BooleanSupplier stopped) {
			return ofTheRuns.run(script, timeZone, inputs, stopped);
		}

		@Override
		public ScriptCheck check(String code, List<InputName> inputs, WaitBudget wait) {
			return ofTheChecks.check(code, inputs, wait);
		}

	}

}
