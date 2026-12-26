package io.opencelium.core.workflow.store;

import java.time.Duration;
import java.util.Iterator;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.testsupport.fake.FakeScriptEngine;
import io.opencelium.execution.script.ScriptCheck;
import io.opencelium.execution.script.ScriptEngine;
import io.opencelium.execution.script.WaitBudget;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.awaitility.Awaitility.await;

/**
 * Only 1 request of an OpenCelium user at a time uses the script engine, from its first check to the end of its
 * examination. A test makes the second request inside the examination of the first one, so most tests need 1 thread.
 */
class ScriptPlacesTest {

	private static final UserPrincipal ANNA = user("anna", "tenant-1", "session-1");

	private static final Duration SHORT_WAIT = Duration.ofMillis(50);

	private static final Duration LONG_WAIT = Duration.ofSeconds(30);

	private final FakeScriptEngine engine = FakeScriptEngine.thatGives(new ScriptCheck.Correct());

	private final ScriptPlaces places = new ScriptPlaces(Optional.of(engine));

	/** The check of the first request has ended, but its examination has not: the place is for the full request. */
	@Test
	void examineGivesNoThreadWhenAnotherRequestOfTheSameUserHasThePlace() {
		WaitBudget wait = new WaitBudget(SHORT_WAIT);

		ScriptCheck second = places.examine(ANNA, first -> {
			check(first, "return 1;", new WaitBudget(LONG_WAIT));
			return places.examine(user("anna", "tenant-1", "session-2"), engine -> check(engine, "return 2;", wait));
		});

		assertThat(second).isEqualTo(new ScriptCheck.NoFreeThread());
		assertThat(wait.remaining()).as("the rest of the wait").isZero();
		assertThat(engine.examinedCodes()).containsExactly("return 1;");
	}

	@Test
	void examineChecksTheCodeWhenOnlyAnotherUserHasAPlace() {
		List<ScriptCheck> others = places.examine(ANNA, first -> {
			check(first, "return 1;", new WaitBudget(LONG_WAIT));
			return List.of(
					places.examine(user("bernd", "tenant-1", "session-3"),
							engine -> check(engine, "return 2;", new WaitBudget(SHORT_WAIT))),
					places.examine(user("anna", "tenant-2", "session-4"),
							engine -> check(engine, "return 3;", new WaitBudget(SHORT_WAIT))));
		});

		assertThat(others).containsExactly(new ScriptCheck.Correct(), new ScriptCheck.Correct());
	}

	@Test
	void examineChecksEachScriptOfARequestWithItsPlace() {
		List<ScriptCheck> checks = places.examine(ANNA,
				engine -> List.of(check(engine, "return 1;", new WaitBudget(SHORT_WAIT)),
						check(engine, "return 2;", new WaitBudget(SHORT_WAIT))));

		assertThat(checks).containsExactly(new ScriptCheck.Correct(), new ScriptCheck.Correct());
		assertThat(engine.examinedCodes()).containsExactly("return 1;", "return 2;");
	}

	@Test
	void examineTakesNoPlaceWhenTheRequestChecksNoScript() {
		ScriptCheck second = places.examine(ANNA,
				_ -> places.examine(ANNA, engine -> check(engine, "return 2;", new WaitBudget(SHORT_WAIT))));

		assertThat(second).isEqualTo(new ScriptCheck.Correct());
	}

	@Test
	void examineTakesTheWaitForThePlaceFromTheBudgetWhenTheFirstRequestEndsInTime() throws Exception {
		CountDownLatch hasThePlace = new CountDownLatch(1);
		CountDownLatch end = new CountDownLatch(1);
		FutureTask<ScriptCheck> first = new FutureTask<>(() -> places.examine(ANNA, engine -> {
			ScriptCheck check = check(engine, "return 1;", new WaitBudget(LONG_WAIT));
			hasThePlace.countDown();
			awaitEndOf(end);
			return check;
		}));
		WaitBudget wait = new WaitBudget(LONG_WAIT);
		FutureTask<ScriptCheck> second = new FutureTask<>(
				() -> places.examine(ANNA, engine -> check(engine, "return 2;", wait)));
		Thread.ofVirtual().start(first);
		assertThat(hasThePlace.await(10, TimeUnit.SECONDS)).isTrue();
		Thread waiting = Thread.ofVirtual().start(second);
		await().until(() -> waiting.getState() == Thread.State.TIMED_WAITING);
		assertThat(engine.examinedCodes()).containsExactly("return 1;");

		end.countDown();

		assertThat(second.get(10, TimeUnit.SECONDS)).isEqualTo(new ScriptCheck.Correct());
		assertThat(first.get(10, TimeUnit.SECONDS)).isEqualTo(new ScriptCheck.Correct());
		assertThat(wait.remaining()).as("the rest of the wait").isPositive().isLessThan(LONG_WAIT);
	}

	/** The clock shows 7 seconds at the start of the wait and 9 seconds at its end. */
	@Test
	void examineTakesTheExactTimeOfTheWaitFromTheBudget() {
		Iterator<Duration> clock = List.of(Duration.ofSeconds(7), Duration.ofSeconds(9)).iterator();
		ScriptPlaces measured = new ScriptPlaces(Optional.of(engine), () -> clock.next().toNanos());
		WaitBudget wait = new WaitBudget(LONG_WAIT);

		measured.examine(ANNA, engine -> check(engine, "return 1;", wait));

		assertThat(wait.remaining()).as("the rest of the wait").isEqualTo(LONG_WAIT.minusSeconds(2));
	}

	@Test
	void examineGivesThePlaceBackWhenTheScriptEngineFails() {
		IllegalStateException failure = new IllegalStateException("The check of a script failed.");
		ScriptPlaces failing = new ScriptPlaces(Optional.of((_, _, _) -> {
			throw failure;
		}));

		for (int request = 1; request <= 2; request++) {
			// The second request reaches the script engine too, so the first one gave the place back.
			assertThatIllegalStateException()
				.isThrownBy(() -> failing.examine(ANNA, engine -> check(engine, "return 1;", new WaitBudget(SHORT_WAIT))))
				.isSameAs(failure);
		}
		assertThat(failing.isEmpty()).as("no place is in use").isTrue();
	}

	/** The contract of the script engine: the exception has no cause, and the thread keeps its interrupt flag. */
	@Test
	void examineStopsTheWaitWhenTheThreadIsInterrupted() {
		places.examine(ANNA, first -> {
			check(first, "return 1;", new WaitBudget(LONG_WAIT));
			Thread.currentThread().interrupt();
			try {
				assertThatExceptionOfType(CancellationException.class)
					.isThrownBy(() -> places.examine(ANNA, engine -> check(engine, "return 2;", new WaitBudget(LONG_WAIT))))
					.withNoCause();
			}
			finally {
				assertThat(Thread.interrupted()).as("the interrupt flag").isTrue();
			}
			return null;
		});

		assertThat(engine.examinedCodes()).containsExactly("return 1;");
		assertThat(places.isEmpty()).as("no place is in use").isTrue();
	}

	@Test
	void isEmptyWhenEachRequestHasEnded() {
		boolean emptyDuringTheRequest = places.examine(ANNA, first -> {
			check(first, "return 1;", new WaitBudget(LONG_WAIT));
			places.examine(ANNA, engine -> check(engine, "return 2;", new WaitBudget(SHORT_WAIT)));
			return places.isEmpty();
		});

		assertThat(emptyDuringTheRequest).isFalse();
		assertThat(places.isEmpty()).isTrue();
	}

	@Test
	void examineGivesNoScriptEngineWhenTheInstallationHasNone() {
		Optional<ScriptEngine> given = new ScriptPlaces(Optional.empty()).examine(ANNA, engine -> engine);

		assertThat(given).isEmpty();
	}

	private static ScriptCheck check(Optional<ScriptEngine> engine, String code, WaitBudget wait) {
		return engine.orElseThrow().check(code, List.of(), wait);
	}

	private static void awaitEndOf(CountDownLatch latch) {
		try {
			assertThat(latch.await(10, TimeUnit.SECONDS)).isTrue();
		}
		catch (InterruptedException interrupted) {
			throw new IllegalStateException("The first request was interrupted.", interrupted);
		}
	}

	private static UserPrincipal user(String userId, String tenant, String sessionId) {
		return new UserPrincipal(userId, TenantId.of(tenant), sessionId, Set.of());
	}

}
