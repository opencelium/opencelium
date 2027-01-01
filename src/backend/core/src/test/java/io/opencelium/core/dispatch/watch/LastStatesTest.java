package io.opencelium.core.dispatch.watch;

import java.time.Duration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.IntStream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.monitoring.OpenRunRecords;
import io.opencelium.core.tenant.CurrentTenant;
import io.opencelium.core.tenant.TenantRunnerFixture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The last writes at the end of core work for each tenant apart, and they end after 10 seconds in each case. A failed write
 * gets a next try. The log names the ended runs without their last state, 20 at the most, and only these runs. An open run
 * continues after the next start, so the end of core does not wait for it.
 * <p>
 * The clock of the 10 seconds stands still until the test moves it.
 */
@Timeout(30)
@ExtendWith(OutputCaptureExtension.class)
class LastStatesTest {

	private static final TenantId ACME = TenantId.of("acme");

	private static final TenantId GLOBEX = TenantId.of("globex");

	/** In real time, far longer than each correct write. */
	private static final Duration LONGEST_WAIT = Duration.ofSeconds(10);

	/** In real time. A call that gave up its writes too early ends in this time. */
	private static final Duration LOOK_AT_AN_OPEN_CALL = Duration.ofSeconds(1);

	private final AtomicLong nanoTime = new AtomicLong();

	private final RunRecords database = new RunRecords();

	private final OpenRunRecords records = mock(OpenRunRecords.class);

	@BeforeEach
	void theRecordsComeFromTheDatabase() {
		when(records.findUnwrittenRuns()).thenAnswer(_ -> database.unwritten());
		when(records.findUnwrittenEnds()).thenAnswer(_ -> database.unwrittenEnds());
		doAnswer(_ -> {
			database.write();
			return null;
		}).when(records).writeStates();
	}

	@AfterEach
	void noWriteStaysOpen() {
		database.letTheHangingWritesEnd();
	}

	@Test
	void writeTriesAgainAndLogsNothingWhenTheFirst2WritesOfATenantFail(CapturedOutput output) {
		database.add(ACME, "acme-run");
		database.failTheNextWrites(2);

		CompletableFuture<Void> call = write(Thread.ofVirtual().factory());

		assertThat(call).as("the call").succeedsWithin(LONGEST_WAIT);
		assertThat(database.writes()).as("the tenant of each write").containsExactly(ACME, ACME, ACME);
		assertThat(output.getAll()).as("the application log").doesNotContain("last states");
	}

	/** Without a limit for the write itself, only the caller can give up the wait for it. */
	@Test
	void writeWritesTheOtherTenantAndLogsOnlyTheLostRunAfter10SecondsWhenTheWriteOf1TenantHangs(
			CapturedOutput output) {
		database.add(ACME, "acme-run");
		database.add(GLOBEX, "globex-run");
		database.hangFor(ACME);

		CompletableFuture<Void> call = write(Thread.ofVirtual().factory());
		await().atMost(LONGEST_WAIT).until(() -> !database.unwritten().containsKey(GLOBEX));
		nanoTime.set(Duration.ofSeconds(10).toNanos() - 1);
		await().during(LOOK_AT_AN_OPEN_CALL).atMost(LONGEST_WAIT).until(() -> !call.isDone());
		assertThat(linesOfTheLostStates(output)).as("the log lines before the end of the 10 seconds").isEmpty();
		nanoTime.set(Duration.ofSeconds(10).toNanos());

		assertThat(call).as("the call").succeedsWithin(LONGEST_WAIT);
		assertThat(linesOfTheLostStates(output)).singleElement()
			.asString()
			.contains(" WARN ", "acme-run")
			.doesNotContain("globex-run");
	}

	@Test
	void writeNames20RunsAndTheNumberOfTheOthersWhen23RunsLoseTheirLastState(CapturedOutput output) {
		IntStream.rangeClosed(1, 23).forEach(i -> database.add(ACME, "acme-run-%02d".formatted(i)));
		database.hangFor(ACME);

		CompletableFuture<Void> call = write(Thread.ofVirtual().factory());
		database.awaitAHangingWrite();
		nanoTime.set(Duration.ofSeconds(10).toNanos());

		assertThat(call).as("the call").succeedsWithin(LONGEST_WAIT);
		assertThat(linesOfTheLostStates(output)).singleElement()
			.asString()
			.contains("acme-run-01", "acme-run-20 and 3 others")
			.doesNotContain("acme-run-21", "acme-run-22", "acme-run-23");
	}

	/** The clock stands still, so a call that waits for a last state of the open run does not end. */
	@Test
	void writeReturnsAndLogsNothingWhenOnlyAnOpenRunHasAnUnwrittenState(CapturedOutput output) {
		database.addOpen(ACME, "open-run");

		CompletableFuture<Void> call = write(Thread.ofVirtual().factory());

		assertThat(call).as("the call").succeedsWithin(LONGEST_WAIT);
		assertThat(output.getAll()).as("the application log").doesNotContain("last states", "open-run");
	}

	@Test
	void writeNamesOnlyTheEndedRunWhenAnOpenRunAlsoHasAnUnwrittenState(CapturedOutput output) {
		database.addOpen(ACME, "open-run");
		database.add(ACME, "ended-run");
		database.hangFor(ACME);

		CompletableFuture<Void> call = write(Thread.ofVirtual().factory());
		database.awaitAHangingWrite();
		nanoTime.set(Duration.ofSeconds(10).toNanos());

		assertThat(call).as("the call").succeedsWithin(LONGEST_WAIT);
		assertThat(linesOfTheLostStates(output)).singleElement().asString().contains(" WARN ", "ended-run");
		assertThat(output.getAll()).as("the application log").doesNotContain("open-run");
	}

	/** The JVM has no memory for the first thread. The text of the fault can hold a value, so the log has only its class. */
	@Test
	void writeWritesTheOtherTenantWhenTheThreadOf1TenantDoesNotStart(CapturedOutput output) {
		database.add(ACME, "acme-run");
		database.add(GLOBEX, "globex-run");
		ThreadFactory threads = new ThreadFactory() {

			private boolean first = true;

			@Override
			public Thread newThread(Runnable work) {
				if (first) {
					first = false;
					throw new OutOfMemoryError("a value of the run");
				}
				return Thread.ofVirtual().unstarted(work);
			}

		};

		CompletableFuture<Void> call = write(threads);
		await().atMost(LONGEST_WAIT).until(() -> database.unwritten().size() == 1);
		nanoTime.set(Duration.ofSeconds(10).toNanos());

		assertThat(call).as("the call").succeedsWithin(LONGEST_WAIT);
		assertThat(database.writes()).as("the tenant of each write").hasSize(1);
		assertThat(linesOfTheLostStates(output)).as("the log lines of the lost states").hasSize(1);
		assertThat(output.getAll()).as("the application log")
			.contains("java.lang.OutOfMemoryError")
			.doesNotContain("a value of the run");
	}

	private CompletableFuture<Void> write(ThreadFactory threads) {
		LastStates lastStates = new LastStates(records, TenantRunnerFixture.inTheCloudMode(), threads, nanoTime::get);
		return CompletableFuture.runAsync(lastStates::write);
	}

	private static List<String> linesOfTheLostStates(CapturedOutput output) {
		return output.getAll().lines().filter(line -> line.contains("did not write the last states")).toList();
	}

	/**
	 * The run records that need a write. A write takes the tenant from the current tenant, as each access to the run records
	 * does, so a write without a current tenant fails. A write that the database refuses throws nothing, and its runs stay.
	 */
	private static final class RunRecords {

		private final CurrentTenant currentTenant = new CurrentTenant();

		private final Map<TenantId, Set<String>> unwritten = new ConcurrentHashMap<>();

		/** An open run always needs a later write, so no write removes it. */
		private final Map<TenantId, Set<String>> open = new ConcurrentHashMap<>();

		private final List<TenantId> writes = new CopyOnWriteArrayList<>();

		private final Set<TenantId> hangFor = ConcurrentHashMap.newKeySet();

		private final CountDownLatch hanging = new CountDownLatch(1);

		private final CountDownLatch end = new CountDownLatch(1);

		private volatile int failures;

		void add(TenantId tenant, String run) {
			unwritten.computeIfAbsent(tenant, _ -> ConcurrentHashMap.newKeySet()).add(run);
		}

		void addOpen(TenantId tenant, String run) {
			open.computeIfAbsent(tenant, _ -> ConcurrentHashMap.newKeySet()).add(run);
		}

		Map<TenantId, Set<String>> unwritten() {
			Map<TenantId, Set<String>> copy = unwrittenEnds();
			open.forEach((tenant, runs) -> copy.computeIfAbsent(tenant, _ -> new HashSet<>()).addAll(runs));
			return copy;
		}

		Map<TenantId, Set<String>> unwrittenEnds() {
			Map<TenantId, Set<String>> copy = new HashMap<>();
			unwritten.forEach((tenant, runs) -> copy.put(tenant, new HashSet<>(runs)));
			return copy;
		}

		void write() throws InterruptedException {
			TenantId tenant = currentTenant.get();
			writes.add(tenant);
			if (hangFor.contains(tenant)) {
				hanging.countDown();
				end.await();
			}
			if (writes.size() > failures) {
				unwritten.remove(tenant);
			}
		}

		void failTheNextWrites(int number) {
			failures = number;
		}

		void hangFor(TenantId tenant) {
			hangFor.add(tenant);
		}

		void awaitAHangingWrite() {
			await().atMost(LONGEST_WAIT).until(() -> hanging.getCount() == 0);
		}

		void letTheHangingWritesEnd() {
			end.countDown();
		}

		/** @return the current tenant of each write, in the order of the writes */
		List<TenantId> writes() {
			return List.copyOf(writes);
		}

	}

}
