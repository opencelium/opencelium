package io.opencelium.core.dispatch.watch;

import java.time.Duration;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.dao.DataAccessResourceFailureException;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.monitoring.OpenRunRecords;
import io.opencelium.core.tenant.CurrentTenant;
import io.opencelium.core.tenant.TenantRunnerFixture;
import io.opencelium.core.testsupport.fake.SilentTransport;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The watch works for each tenant apart. The database call of a tenant that never ends, or that fails, holds no write and
 * no stop of another tenant. Blocked calls do not add up, and the tenant gets its work again after the end of the call.
 * <p>
 * The tenants ACME and GLOBEX have open runs in each test. The watch gets ACME first, so its trouble comes before the work
 * of GLOBEX.
 */
@Timeout(30)
@ExtendWith(OutputCaptureExtension.class)
class RunWatchTest {

	private static final TenantId ACME = TenantId.of("acme");

	private static final TenantId GLOBEX = TenantId.of("globex");

	/** Far longer than each correct round. */
	private static final Duration LONGEST_WAIT = Duration.ofSeconds(10);

	private final DatabaseCalls database = new DatabaseCalls();

	private final OpenRunRecords records = mock(OpenRunRecords.class);

	private final SilentTransport transport = new SilentTransport();

	private final List<Thread> threads = new CopyOnWriteArrayList<>();

	private final RunWatch watch = new RunWatch(records, TenantRunnerFixture.inTheCloudMode(), transport, _ -> {
	}, work -> {
		Thread thread = Thread.ofVirtual().unstarted(work);
		threads.add(thread);
		return thread;
	});

	@BeforeEach
	void twoTenantsHaveOpenRuns() {
		when(records.tenants()).thenAnswer(_ -> new LinkedHashSet<>(List.of(ACME, GLOBEX)));
		when(records.writeStatesAndFindStops()).thenAnswer(_ -> database.call());
	}

	@AfterEach
	void noCallStaysOpen() {
		database.letTheHangingCallsEnd();
	}

	@Test
	void roundGivesTheStopsOfATenantToTheTransportWhenTheCallOfAnotherTenantHangs() {
		database.hangFor(ACME);

		database.keepStop(GLOBEX, "globex-run-1");
		runARound();
		assertThat(transport.stops()).as("the stops after the first round").containsExactly("globex-run-1");

		database.keepStop(GLOBEX, "globex-run-2");
		runARound();
		assertThat(transport.stops()).as("the stops after a later round")
			.containsExactly("globex-run-1", "globex-run-2");
		assertThat(database.hangingCalls()).as("the calls that still hang").isEqualTo(1);
	}

	@Test
	void roundStartsNoSecondCallOfATenantWhenItsFirstCallHangs() {
		database.hangFor(ACME);

		runARound();
		runARound();
		runARound();

		assertThat(database.calls()).as("the tenant of each call")
			.containsExactlyInAnyOrder(ACME, GLOBEX, GLOBEX, GLOBEX);
	}

	@Test
	void roundGivesTheStopOfATenantToTheTransportWhenItsHangingCallEnded() {
		database.hangFor(ACME);
		runARound();
		database.letTheHangingCallsEnd();
		awaitTheEndOfTheWork();

		database.keepStop(ACME, "acme-run");
		runARound();

		assertThat(database.calls()).as("the tenant of each call")
			.containsExactlyInAnyOrder(ACME, GLOBEX, ACME, GLOBEX);
		assertThat(transport.stops()).as("the stops").containsExactly("acme-run");
	}

	@Test
	void roundGivesTheStopsOfEachOtherTenantAndAsksAgainWhenTheCallOfATenantFails() {
		database.failFor(ACME);
		database.keepStop(GLOBEX, "globex-run");
		runARound();
		assertThat(transport.stops()).as("the stops after the round with the failure").containsExactly("globex-run");

		database.answerAgain();
		database.keepStop(ACME, "acme-run");
		runARound();
		assertThat(transport.stops()).as("the stops after a later round").containsExactly("globex-run", "acme-run");
	}

	/** The text of an exception of the database can hold a value of the run, so the log line has only the class. */
	@Test
	void roundLogsTheClassOfTheFailureWithoutItsTextWhenTheCallOfATenantFails(CapturedOutput output) {
		database.failFor(ACME);

		runARound();

		assertThat(database.calls()).as("the tenant of each call").containsExactlyInAnyOrder(ACME, GLOBEX);
		assertThat(linesOfTheFailures(output)).as("the log lines about the failure").hasSize(1);
		assertThat(output.getAll()).as("the application log").doesNotContain(DatabaseCalls.TEXT_OF_THE_FAILURE);
	}

	/** A database can be down for hours, and the watch has 2 rounds in each second. */
	@Test
	void roundLogsOnlyTheFirstFailureOfATenantUntilItsCallIsSuccessfulWhenTheCallsFail(CapturedOutput output) {
		database.failFor(ACME);
		runARound();
		runARound();
		runARound();
		assertThat(linesOfTheFailures(output)).as("the log lines after 3 failures").hasSize(1);

		database.answerAgain();
		runARound();
		database.failFor(ACME);
		runARound();
		runARound();

		assertThat(linesOfTheFailures(output)).as("the log lines after a successful call and 2 more failures").hasSize(2);
	}

	@Test
	void roundAsksForEachTenantAsTheCurrentTenantWhenTwoTenantsHaveOpenRuns() {
		database.keepStop(ACME, "acme-run");
		database.keepStop(GLOBEX, "globex-run");

		runARound();

		assertThat(database.calls()).as("the current tenant of each call").containsExactlyInAnyOrder(ACME, GLOBEX);
		assertThat(transport.stops()).as("the stops").containsExactlyInAnyOrder("acme-run", "globex-run");
	}

	private static List<String> linesOfTheFailures(CapturedOutput output) {
		return output.getAll().lines().filter(line -> line.contains("DataAccessResourceFailureException")).toList();
	}

	/** Returns when each work of the round ended or hangs in the call of its tenant. */
	private void runARound() {
		watch.round();
		awaitTheEndOfTheWork();
	}

	private void awaitTheEndOfTheWork() {
		await().atMost(LONGEST_WAIT)
			.until(() -> threads.stream()
				.allMatch(thread -> thread.getState() == Thread.State.TERMINATED || database.hangsIn(thread)));
	}

	/**
	 * The write and the read of 1 tenant in 1 round. The call takes the tenant from the current tenant, as each access to
	 * the run records does, so a call without a current tenant fails.
	 */
	private static final class DatabaseCalls {

		static final String TEXT_OF_THE_FAILURE = "a value of the run";

		private final CurrentTenant currentTenant = new CurrentTenant();

		private final List<TenantId> calls = new CopyOnWriteArrayList<>();

		private final Map<TenantId, String> stops = new ConcurrentHashMap<>();

		private final Set<TenantId> hangFor = ConcurrentHashMap.newKeySet();

		private final Set<TenantId> failFor = ConcurrentHashMap.newKeySet();

		private final Set<Thread> hanging = ConcurrentHashMap.newKeySet();

		private final CountDownLatch end = new CountDownLatch(1);

		Set<String> call() throws InterruptedException {
			TenantId tenant = currentTenant.get();
			calls.add(tenant);
			if (failFor.contains(tenant)) {
				throw new DataAccessResourceFailureException(TEXT_OF_THE_FAILURE);
			}
			if (hangFor.contains(tenant)) {
				hanging.add(Thread.currentThread());
				end.await();
				return Set.of();
			}
			String stopped = stops.get(tenant);
			return stopped == null ? Set.of() : Set.of(stopped);
		}

		/** @param run the only open run of the tenant with a stop; the run before it ended */
		void keepStop(TenantId tenant, String run) {
			stops.put(tenant, run);
		}

		void hangFor(TenantId tenant) {
			hangFor.add(tenant);
		}

		void failFor(TenantId tenant) {
			failFor.add(tenant);
		}

		/** The runs with a stop ended in the meantime, so the next call gives only a stop that comes after this. */
		void answerAgain() {
			failFor.clear();
			stops.clear();
		}

		/** Each hanging call ends without a stop, and no later call hangs. */
		void letTheHangingCallsEnd() {
			hangFor.clear();
			hanging.clear();
			end.countDown();
		}

		boolean hangsIn(Thread thread) {
			return hanging.contains(thread);
		}

		int hangingCalls() {
			return hanging.size();
		}

		/** @return the current tenant of each call, in the order of the calls */
		List<TenantId> calls() {
			return List.copyOf(calls);
		}

	}

}
