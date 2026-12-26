package io.opencelium.core.workflow.store;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.function.LongSupplier;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.execution.script.InputName;
import io.opencelium.execution.script.ScriptCheck;
import io.opencelium.execution.script.ScriptEngine;
import io.opencelium.execution.script.WaitBudget;

/**
 * The places at the script engine: each OpenCelium user has 1, so only 1 request of the user at a time checks its scripts.
 * The script engine has few threads for all users. Without the places, 1 user with many requests and slow scripts could
 * hold each thread, and no other user could save a script.
 * <p>
 * A request takes the place at its first check and keeps it until its examination ends, so a request without a script to
 * check never waits. A different request of the same user waits for the place, and this wait is a part of its wait for a
 * thread of the script engine. The places are those of this process, as the threads are.
 */
@Component
class ScriptPlaces {

	private final Optional<ScriptEngine> scriptEngine;

	private final LongSupplier nanoTime;

	/** Only the users with a request that has the place or waits for it, so that the map does not grow with each user. */
	private final ConcurrentMap<User, Place> places = new ConcurrentHashMap<>();

	/** @param scriptEngine the script engine of the installation; empty when it has none, as in the cloud mode */
	@Autowired
	ScriptPlaces(Optional<ScriptEngine> scriptEngine) {
		this(scriptEngine, System::nanoTime);
	}

	/**
	 * @param nanoTime the clock that measures how long a request waits for its place, which gives nanoseconds as
	 *                 {@link System#nanoTime()} does. Each wait reads it 2 times: at its start and at its end.
	 */
	ScriptPlaces(Optional<ScriptEngine> scriptEngine, LongSupplier nanoTime) {
		this.scriptEngine = scriptEngine;
		this.nanoTime = nanoTime;
	}

	/**
	 * Runs the examination of 1 request, and gives the place of the sender back at its end, also after an exception.
	 *
	 * @param sender      the OpenCelium user who sends the request
	 * @param examination gets the script engine of the installation, for use on the current thread and only until the
	 *                    examination ends; empty when the installation has none. A check that gets no place in time has the
	 *                    result {@link ScriptCheck.NoFreeThread}.
	 * @return the result of the examination
	 */
	<T> T examine(UserPrincipal sender, Function<Optional<ScriptEngine>, T> examination) {
		if (scriptEngine.isEmpty()) {
			return examination.apply(scriptEngine);
		}
		try (EngineOfARequest engine = new EngineOfARequest(new User(sender.tenantId(), sender.userId()),
				scriptEngine.get())) {
			return examination.apply(Optional.of(engine));
		}
	}

	/** @return {@code true} when no request has a place or waits for one */
	boolean isEmpty() {
		return places.isEmpty();
	}

	/** @return {@code true} when the request has the place now; {@code false} when the wait reached its limit */
	private boolean take(User user, WaitBudget wait) {
		Place place = places.compute(user, (_, current) -> {
			Place used = current == null ? new Place() : current;
			used.requests++;
			return used;
		});
		boolean taken = false;
		long start = nanoTime.getAsLong();
		try {
			taken = place.free.tryAcquire(wait.remaining().toNanos(), TimeUnit.NANOSECONDS);
			return taken;
		}
		catch (InterruptedException _) {
			Thread.currentThread().interrupt();
			throw new CancellationException("The wait for the check of a script was stopped before its end.");
		}
		finally {
			wait.take(Duration.ofNanos(nanoTime.getAsLong() - start));
			if (!taken) {
				leave(user);
			}
		}
	}

	private void giveBack(User user) {
		places.get(user).free.release();
		leave(user);
	}

	private void leave(User user) {
		places.computeIfPresent(user, (_, place) -> --place.requests == 0 ? null : place);
	}

	/** 2 tenants can have a user with the same ID. */
	private record User(TenantId tenant, String userId) {

	}

	private static final class Place {

		/** The place goes to the request that waits longest. */
		private final Semaphore free = new Semaphore(1, true);

		/** The requests that have the place or wait for it. Only the atomic operations of the map read and change it. */
		private int requests;

	}

	/** The script engine for 1 request, which takes the place of its sender before the first check. */
	private final class EngineOfARequest implements ScriptEngine, AutoCloseable {

		private final User sender;

		private final ScriptEngine engine;

		private boolean hasThePlace;

		EngineOfARequest(User sender, ScriptEngine engine) {
			this.sender = sender;
			this.engine = engine;
		}

		@Override
		public ScriptCheck check(String code, List<InputName> inputs, WaitBudget wait) {
			if (!hasThePlace) {
				hasThePlace = take(sender, wait);
			}
			return hasThePlace ? engine.check(code, inputs, wait) : new ScriptCheck.NoFreeThread();
		}

		@Override
		public void close() {
			if (hasThePlace) {
				hasThePlace = false;
				giveBack(sender);
			}
		}

	}

}
