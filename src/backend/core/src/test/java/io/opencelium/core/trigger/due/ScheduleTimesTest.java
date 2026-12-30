package io.opencelium.core.trigger.due;

import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.AppenderBase;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Named;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessResourceFailureException;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.tenant.CurrentTenant;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.tenant.TenantRunnerFixture;
import io.opencelium.core.testsupport.MutableClock;
import io.opencelium.core.testsupport.TenantTasks;
import io.opencelium.core.testsupport.UninterruptibleWait;
import io.opencelium.core.trigger.schedule.DueScheduleService;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willAnswer;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.mock;

/// The list is in memory here, with the same conditions as in the database. [ScheduleTimesIntegrationTest] examines the
/// conditions of the database.
@Timeout(30)
class ScheduleTimesTest {

	private static final TenantId ACME = TenantId.of("acme");

	private static final TenantId GLOBEX = TenantId.of("globex");

	private static final TenantId INITECH = TenantId.of("initech");

	private static final Instant NOW = Instant.parse("2030-01-02T02:01:00Z");

	private static final Instant IN_1_MINUTE = Instant.parse("2030-01-02T02:02:00Z");

	/// The text of an exception can hold a value of a workflow.
	private static final String TEXT = "text-" + UUID.randomUUID();

	private static final Duration LONGEST_WAIT = Duration.ofSeconds(5);

	private static final Duration LONGEST_HOLD = Duration.ofSeconds(20);

	private final MutableClock clock = new MutableClock(NOW);

	private final CurrentTenant currentTenant = new CurrentTenant();

	private final TenantRunner tenantRunner = TenantRunnerFixture.inTheCloudMode();

	private final Map<String, ScheduleTimesDocument> list = new ConcurrentHashMap<>();

	/// The earliest next time of the stored schedules of each tenant.
	private final Map<TenantId, Instant> earliest = new ConcurrentHashMap<>();

	private final Map<TenantId, Runnable> stepsOfALook = new ConcurrentHashMap<>();

	private final List<TenantId> looks = new CopyOnWriteArrayList<>();

	private final List<Thread> threads = new CopyOnWriteArrayList<>();

	private final AtomicBoolean withoutMemoryForAThread = new AtomicBoolean();

	private final ScheduleTimesRepository entries = mock(ScheduleTimesRepository.class);

	private final DueScheduleService schedules = mock(DueScheduleService.class);

	private final DueSchedules dueSchedules = mock(DueSchedules.class);

	private final ScheduleTimes scheduleTimes = new ScheduleTimes(entries, currentTenant);

	private final DueTenants dueTenants = new DueTenants(entries, schedules, dueSchedules, tenantRunner, clock,
			this::aNewThread);

	private final SelfHostScheduleTimes selfHostScheduleTimes = new SelfHostScheduleTimes(entries, clock);

	private final LinesOfTheTimer log = new LinesOfTheTimer();

	@BeforeEach
	void keepTheListInMemory() {
		willAnswer(call -> {
			keep(call.getArgument(0), call.getArgument(1));
			return null;
		}).given(entries).keepIfEarlier(any(), any());
		given(entries.findDue(any())).willAnswer(call -> list.values()
			.stream()
			.filter(entry -> !entry.nextRunAt().isAfter(call.getArgument(0)))
			.sorted(Comparator.comparing(ScheduleTimesDocument::tenantId))
			.toList());
		willAnswer(call -> {
			keepTheEarliest(call.getArgument(0), call.getArgument(1));
			return null;
		}).given(entries).keepTheEarliest(any(), any());
		given(schedules.findEarliestNextTime())
			.willAnswer(_ -> Optional.ofNullable(earliest.get(currentTenant.get())));
		willAnswer(call -> {
			TenantId tenant = call.getArgument(0);
			looks.add(tenant);
			stepsOfALook.getOrDefault(tenant, () -> {
			}).run();
			return null;
		}).given(dueSchedules).look(any());
		log.start();
		loggerOfTheTimer().addAppender(log);
	}

	@AfterEach
	void endTheRecordOfTheLog() {
		loggerOfTheTimer().detachAppender(log);
	}

	private void keep(TenantId tenant, Instant nextRunAt) {
		list.merge(tenant.value(), anEntry(tenant.value(), nextRunAt), (stored, added) -> anEntry(tenant.value(),
				stored.nextRunAt().isBefore(added.nextRunAt()) ? stored.nextRunAt() : added.nextRunAt()));
	}

	private void keepTheEarliest(ScheduleTimesDocument read, @Nullable Instant nextRunAt) {
		list.computeIfPresent(read.tenantId(), (tenant, stored) -> {
			if (!stored.lastWrite().equals(read.lastWrite())) {
				return stored;
			}
			return nextRunAt == null ? null : new ScheduleTimesDocument(tenant, nextRunAt, stored.lastWrite());
		});
	}

	private static ScheduleTimesDocument anEntry(String tenant, Instant nextRunAt) {
		return new ScheduleTimesDocument(tenant, nextRunAt, UUID.randomUUID().toString());
	}

	@Test
	void lookGoesOnlyToTheTenantsWhoseTimeCame() {
		keep(ACME, NOW);
		keep(GLOBEX, NOW.plusMillis(1));
		keep(INITECH, NOW.minus(Duration.ofDays(1)));

		lookUntilTheEnd();

		assertThat(looks).containsExactlyInAnyOrder(ACME, INITECH);
	}

	@Test
	void theNextLookGoesToTheTenantOnlyAtTheEarliestNextTimeOfItsSchedules() {
		keep(ACME, NOW);
		earliest.put(ACME, IN_1_MINUTE);

		lookUntilTheEnd();
		clock.set(IN_1_MINUTE.minusMillis(1));
		lookUntilTheEnd();
		assertThat(looks).as("the looks before the next time").containsExactly(ACME);
		clock.set(IN_1_MINUTE);
		lookUntilTheEnd();

		assertThat(looks).as("the looks at the next time").containsExactly(ACME, ACME);
	}

	@Test
	void noLaterLookGoesToTheTenantWhenNoneOfItsSchedulesHasANextTime() {
		keep(ACME, NOW);

		lookUntilTheEnd();
		clock.advance(Duration.ofDays(3_650));
		lookUntilTheEnd();

		assertThat(looks).containsExactly(ACME);
	}

	/// The look reads the schedules, and then an OpenCelium user makes one with an earlier next time than all of them.
	@Test
	void theNextLookComesAtTheTimeOfANewScheduleWhenItsWriteCameAfterTheReadOfTheOpenLook() {
		Instant ofTheNewOne = NOW.plusSeconds(10);
		keep(ACME, NOW);
		earliest.put(ACME, IN_1_MINUTE);
		willAnswer(_ -> {
			Optional<Instant> read = Optional.of(earliest.get(currentTenant.get()));
			if (ofTheNewOne.isBefore(read.get())) {
				CompletableFuture.runAsync(() -> keepAround(ACME, ofTheNewOne, () -> earliest.put(ACME, ofTheNewOne)))
					.join();
			}
			return read;
		}).given(schedules).findEarliestNextTime();

		lookUntilTheEnd();
		clock.set(ofTheNewOne);
		looks.clear();
		lookUntilTheEnd();

		assertThat(looks).as("the looks at the time of the new schedule").containsExactly(ACME);
	}

	@Test
	void aTenantGetsNoSecondLookAndTheOtherOneGetsEachOfItsLooksWhenTheFirstLookHangs() {
		CountDownLatch endOfTheHold = new CountDownLatch(1);
		keepDueAfterEachLook(ACME, GLOBEX);
		stepsOfALook.put(ACME, () -> awaitTheEndOf(endOfTheHold));

		try {
			await().atMost(LONGEST_WAIT).untilAsserted(() -> {
				dueTenants.look();
				assertThat(looksAt(GLOBEX)).as("the looks at the other tenant").isGreaterThanOrEqualTo(3);
			});
			assertThat(looksAt(ACME)).as("the looks at the tenant that hangs").isEqualTo(1);
		}
		finally {
			endOfTheHold.countDown();
		}

		await().atMost(LONGEST_WAIT).untilAsserted(() -> {
			dueTenants.look();
			assertThat(looksAt(ACME)).as("the looks after the end of the hold").isGreaterThanOrEqualTo(2);
		});
	}

	/// Each look starts a schedule only 1 time. So a schedule for each second needs a look for each missed one, or it stays
	/// late and loses times. After 3 missed looks its time is a missed time, and 1 look comes to the last time.
	@ParameterizedTest(name = "{0} missed looks")
	@CsvSource({ "1, 1", "2, 2", "5, 2" })
	void looksFollowDirectlyAfterTheOpenOneWhenTheTenantWasDueAgainDuringIt(int missed, int following) {
		CountDownLatch endOfTheHold = new CountDownLatch(1);
		keepDueAfterEachLook(ACME);
		stepsOfALook.put(ACME, () -> awaitTheEndOf(endOfTheHold));
		try {
			lookUntilEachLookIsOpen(ACME);
			IntStream.range(0, missed).forEach(_ -> dueTenants.look());
		}
		finally {
			endOfTheHold.countDown();
		}

		awaitTheEndOfTheThreads();

		assertThat(looks).as("the looks without a new one of the timer").hasSize(1 + following);
	}

	@Test
	void noLookFollowsTheOpenOneWhenTheTenantHasNoDueScheduleAnyMore() {
		CountDownLatch endOfTheHold = new CountDownLatch(1);
		keep(ACME, NOW);
		earliest.put(ACME, IN_1_MINUTE);
		stepsOfALook.put(ACME, () -> awaitTheEndOf(endOfTheHold));
		try {
			lookUntilEachLookIsOpen(ACME);
			dueTenants.look();
		}
		finally {
			endOfTheHold.countDown();
		}

		await().atMost(LONGEST_WAIT).until(() -> times().equals(Map.of("acme", IN_1_MINUTE)));
		await().during(Duration.ofMillis(200))
			.atMost(LONGEST_WAIT)
			.untilAsserted(() -> assertThat(looks).containsExactly(ACME));
	}

	@Test
	void theNextLookGoesToTheTenantWhenTheListFailsAtTheEndOfTheOpenOne() {
		CountDownLatch endOfTheHold = new CountDownLatch(1);
		AtomicBoolean withoutTheList = new AtomicBoolean();
		keepDueAfterEachLook(ACME);
		willAnswer(_ -> {
			if (withoutTheList.get()) {
				throw new DataAccessResourceFailureException(TEXT);
			}
			return List.copyOf(list.values());
		}).given(entries).findDue(any());
		stepsOfALook.put(ACME, () -> awaitTheEndOf(endOfTheHold));
		try {
			lookUntilEachLookIsOpen(ACME);
			dueTenants.look();
			withoutTheList.set(true);
		}
		finally {
			endOfTheHold.countDown();
		}
		awaitTheEndOfTheThreads();
		assertThat(looks).as("the looks without the list").containsExactly(ACME);
		assertThat(log.tenants).as("the tenant of each line").containsExactly("acme");
		assertThat(log.texts).as("the lines").noneMatch(text -> text.contains(TEXT));
		withoutTheList.set(false);

		lookUntilTheEnd();

		assertThat(looks).as("the looks with the list again").containsExactly(ACME, ACME);
	}

	@Test
	void noLookFollowsTheOpenOneWhenTheStopEndsIt() {
		CountDownLatch noAnswer = new CountDownLatch(1);
		keepDueAfterEachLook(ACME);
		stepsOfALook.put(ACME, () -> awaitTheEndOf(noAnswer));
		lookUntilEachLookIsOpen(ACME);
		dueTenants.look();

		dueTenants.stop(LONGEST_WAIT);

		await().during(Duration.ofMillis(200))
			.atMost(LONGEST_WAIT)
			.untilAsserted(() -> assertThat(looks).containsExactly(ACME));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("failures")
	void eachLookGoesToBothTenantsAndTheLogHas1LineForTheFirstOfSomeFailuresWhenTheLooksAt1TenantFail(
			Supplier<Throwable> failure) {
		keepDueAfterEachLook(ACME, GLOBEX);
		stepsOfALook.put(ACME, () -> fail(failure));

		lookUntilTheEnd();
		lookUntilTheEnd();

		assertThat(looks).as("the looks").containsExactlyInAnyOrder(ACME, GLOBEX, ACME, GLOBEX);
		assertThat(log.tenants).as("the tenant of each line after 2 failures").containsExactly("acme");
		stepsOfALook.remove(ACME);
		lookUntilTheEnd();
		stepsOfALook.put(ACME, () -> fail(failure));
		lookUntilTheEnd();
		lookUntilTheEnd();
		assertThat(log.tenants).as("the tenant of each line after a correct look and 2 more failures")
			.containsExactly("acme", "acme");
		assertThat(log.texts).as("the lines")
			.allSatisfy(text -> assertThat(text).contains(failure.get().getClass().getSimpleName())
				.doesNotContain(TEXT));
	}

	static Stream<Named<Supplier<Throwable>>> failures() {
		return Stream.of(Named.of("no database", () -> new DataAccessResourceFailureException(TEXT)),
				Named.of("a full memory", () -> new OutOfMemoryError(TEXT)));
	}

	@Test
	void lookGoesToTheOtherTenantWhenAnEntryOfTheListNamesNoCorrectTenantId() {
		list.put("ACME, Inc.", anEntry("ACME, Inc.", NOW));
		keep(GLOBEX, NOW);

		lookUntilTheEnd();

		assertThat(looks).containsExactly(GLOBEX);
	}

	@Test
	void theNextLookGoesToTheTenantWhenNoThreadStartedForTheLastOne() {
		keep(ACME, NOW);
		withoutMemoryForAThread.set(true);
		// The timer catches a failure too, so it does no harm when this one comes to it.
		catchThrowable(dueTenants::look);
		assertThat(looks).as("the looks without a thread").isEmpty();
		withoutMemoryForAThread.set(false);

		lookUntilTheEnd();

		assertThat(looks).containsExactly(ACME);
	}

	@Test
	void stopInterruptsTheOpenLooksAndReturnsBeforeTheLimitWithoutALineInTheLog() {
		CountDownLatch noAnswer = new CountDownLatch(1);
		keepDueAfterEachLook(ACME, GLOBEX);
		stepsOfALook.put(ACME, () -> awaitTheEndOf(noAnswer));
		stepsOfALook.put(GLOBEX, () -> awaitTheEndOf(noAnswer));
		lookUntilEachLookIsOpen(ACME, GLOBEX);

		assertTimeoutPreemptively(LONGEST_WAIT, () -> dueTenants.stop(LONGEST_HOLD));

		assertThat(threads).as("the threads of the looks after the stop").hasSize(2).noneMatch(Thread::isAlive);
		assertThat(log.texts).as("the lines about the interrupted looks").isEmpty();
	}

	/// The timer can start again in the same process.
	@Test
	void aLookAfterTheStopGoesToTheTenantOfTheInterruptedLookAgain() {
		CountDownLatch noAnswer = new CountDownLatch(1);
		keepDueAfterEachLook(ACME);
		stepsOfALook.put(ACME, () -> awaitTheEndOf(noAnswer));
		lookUntilEachLookIsOpen(ACME);
		dueTenants.stop(LONGEST_WAIT);
		stepsOfALook.clear();
		looks.clear();

		lookUntilTheEnd();

		assertThat(looks).containsExactly(ACME);
	}

	@Test
	void noTenantGetsALookWhenTheStopComesWhileALookStillReadsTheList() {
		CountDownLatch asked = new CountDownLatch(1);
		CountDownLatch answer = new CountDownLatch(1);
		keepDueAfterEachLook(ACME);
		List<ScheduleTimesDocument> due = List.copyOf(list.values());
		willAnswer(_ -> {
			asked.countDown();
			awaitTheEndOf(answer);
			return due;
		}).given(entries).findDue(any());
		CompletableFuture<Void> look = CompletableFuture.runAsync(dueTenants::look, Thread::startVirtualThread);
		await().atMost(LONGEST_WAIT).until(() -> asked.getCount() == 0 || look.isDone());

		assertTimeoutPreemptively(LONGEST_WAIT, () -> dueTenants.stop(Duration.ofSeconds(1)));
		answer.countDown();

		assertThat(look).as("the look from before the stop").succeedsWithin(LONGEST_WAIT);
		awaitTheEndOfTheThreads();
		assertThat(looks).isEmpty();
	}

	/// A look waits for its open starts without a reaction to an interrupt.
	@Test
	void stopReturnsAfterTheLimitForAllLooksTogetherWhenNoLookEnds() {
		CountDownLatch endOfTheStarts = new CountDownLatch(1);
		keepDueAfterEachLook(ACME, GLOBEX, INITECH);
		List.of(ACME, GLOBEX, INITECH)
			.forEach(tenant -> stepsOfALook.put(tenant, () -> UninterruptibleWait.until(endOfTheStarts)));
		try {
			lookUntilEachLookIsOpen(ACME, GLOBEX, INITECH);
			long begin = System.nanoTime();

			assertTimeoutPreemptively(LONGEST_WAIT, () -> dueTenants.stop(Duration.ofSeconds(1)));

			assertThat(Duration.ofNanos(System.nanoTime() - begin)).as("the time of the stop")
				.isBetween(Duration.ofMillis(900), Duration.ofMillis(2_500));
		}
		finally {
			endOfTheStarts.countDown();
		}
	}

	/// The second row is the list after an instance with an older version of core kept an earlier schedule.
	@ParameterizedTest
	@NullSource
	@ValueSource(strings = "2030-01-03T01:30:00Z")
	void keepTheTenantDueLetsTheFirstLookCalculateTheEarliestTimeOfTheSchedulesFromBeforeTheList(
			@Nullable Instant inTheListBefore) {
		DueTenants inTheSelfHostMode = new DueTenants(entries, schedules, dueSchedules,
				TenantRunnerFixture.inTheSelfHostMode(), clock, this::aNewThread);
		earliest.put(TenantId.SELF_HOST, IN_1_MINUTE);
		if (inTheListBefore != null) {
			keep(TenantId.SELF_HOST, inTheListBefore);
		}

		selfHostScheduleTimes.keepTheTenantDue();
		inTheSelfHostMode.look();
		awaitTheEndOfTheThreads();

		assertThat(looks).as("the first look").containsExactly(TenantId.SELF_HOST);
		assertThat(times()).containsExactly(Map.entry("self-host-tenant", IN_1_MINUTE));
	}

	@Test
	void keepTheTenantDueGivesTheFailureToItsCallerWhenTheListCannotKeepTheTime() {
		DataAccessResourceFailureException failure = new DataAccessResourceFailureException(TEXT);
		willThrow(failure).given(entries).keepIfEarlier(any(), any());

		assertThatThrownBy(selfHostScheduleTimes::keepTheTenantDue).isSameAs(failure);
	}

	/// Core can end at each moment of the write, and then nothing keeps the time any more.
	@Test
	void keepAroundHasTheTimeOfOnlyTheCurrentTenantInTheListWhenTheWriteBegins() {
		keep(GLOBEX, IN_1_MINUTE);

		Map<String, Instant> atTheWrite = keepAround(ACME, NOW, this::times);

		assertThat(atTheWrite).isEqualTo(Map.of("acme", NOW, "globex", IN_1_MINUTE));
	}

	/// The look of the timer reads the schedules before the write, and it finds none.
	@Test
	void keepAroundHasTheTimeInTheListAgainWhenALookRemovesItBeforeTheWrite() {
		String result = keepAround(ACME, NOW, () -> {
			list.clear();
			return "written";
		});

		assertThat(result).as("the result of the write").isEqualTo("written");
		assertThat(times()).containsExactly(Map.entry("acme", NOW));
	}

	/// The database can do a write although its answer does not come back to core.
	@Test
	void keepAroundHasTheTimeInTheListAndGivesTheFailureWhenTheWriteFailsAfterALookRemovedTheTime() {
		DataAccessResourceFailureException failure = new DataAccessResourceFailureException(TEXT);

		assertThatThrownBy(() -> keepAround(ACME, NOW, () -> {
			list.clear();
			throw failure;
		})).isSameAs(failure);

		assertThat(times()).containsExactly(Map.entry("acme", NOW));
	}

	@Test
	void keepAroundDoesNotWriteWhenTheListCannotKeepTheTime() {
		AtomicBoolean written = new AtomicBoolean();
		willThrow(new DataAccessResourceFailureException(TEXT)).given(entries).keepIfEarlier(any(), any());

		assertThatThrownBy(() -> keepAround(ACME, NOW, () -> written.getAndSet(true)))
			.isExactlyInstanceOf(DataAccessResourceFailureException.class);

		assertThat(written).as("the write of the schedule").isFalse();
	}

	/// After a failure of the request, the user makes the schedule again, and then there are 2 of them.
	@Test
	void keepAroundGivesTheResultAndLogs1WarningWithoutTheTextWhenTheListFailsAfterTheWrite() {
		failAfterTheFirstTime();

		String result = keepAround(ACME, NOW, () -> "written");

		assertThat(result).as("the result of the write").isEqualTo("written");
		assertThat(times()).containsExactly(Map.entry("acme", NOW));
		assertThat(log.levels).as("the level of each line").containsExactly(Level.WARN);
		assertThat(log.tenants).as("the tenant of each line").containsExactly("acme");
		assertThat(log.texts).as("the lines")
			.allSatisfy(text -> assertThat(text).contains("schedule", "DataAccessResourceFailureException")
				.doesNotContain(TEXT));
	}

	@Test
	void keepAroundGivesTheFailureOfTheWriteWhenTheListAlsoFailsAfterIt() {
		IllegalStateException ofTheWrite = new IllegalStateException(TEXT);
		failAfterTheFirstTime();

		assertThatThrownBy(() -> keepAround(ACME, NOW, () -> {
			throw ofTheWrite;
		})).isSameAs(ofTheWrite);
		assertThat(log.texts).as("the lines").noneMatch(text -> text.contains(TEXT));
	}

	private void failAfterTheFirstTime() {
		willAnswer(call -> {
			keep(call.getArgument(0), call.getArgument(1));
			return null;
		}).willThrow(new DataAccessResourceFailureException(TEXT)).given(entries).keepIfEarlier(any(), any());
	}

	private <T> T keepAround(TenantId tenant, Instant nextRunAt, Supplier<T> write) {
		return TenantTasks.call(tenantRunner, tenant, () -> scheduleTimes.keepAround(nextRunAt, write));
	}

	private Map<String, Instant> times() {
		Map<String, Instant> times = new ConcurrentHashMap<>();
		list.forEach((tenant, entry) -> times.put(tenant, entry.nextRunAt()));
		return times;
	}

	private void keepDueAfterEachLook(TenantId... tenants) {
		for (TenantId tenant : tenants) {
			keep(tenant, NOW);
			earliest.put(tenant, NOW);
		}
	}

	private void lookUntilTheEnd() {
		dueTenants.look();
		awaitTheEndOfTheThreads();
	}

	/// A look can make a thread, see the stop, and never start it. A join with such a thread throws.
	private void awaitTheEndOfTheThreads() {
		assertThat(threads).as("the threads of the looks")
			.filteredOn(thread -> thread.getState() != Thread.State.NEW)
			.allSatisfy(thread -> assertThat(thread.join(LONGEST_WAIT)).as("the end of a look").isTrue());
	}

	private void lookUntilEachLookIsOpen(TenantId... tenants) {
		dueTenants.look();
		await().atMost(LONGEST_WAIT)
			.untilAsserted(() -> assertThat(looks).as("the open looks").containsExactlyInAnyOrder(tenants));
	}

	private long looksAt(TenantId tenant) {
		return looks.stream().filter(tenant::equals).count();
	}

	private static void awaitTheEndOf(CountDownLatch hold) {
		try {
			assertThat(hold.await(LONGEST_HOLD.toSeconds(), TimeUnit.SECONDS)).as("the end of the hold").isTrue();
		}
		catch (InterruptedException interrupted) {
			throw new IllegalStateException("The held look was interrupted.", interrupted);
		}
	}

	private static void fail(Supplier<Throwable> failure) {
		switch (failure.get()) {
			case RuntimeException exception -> throw exception;
			case Error error -> throw error;
			case Throwable other -> throw new IllegalArgumentException("A look throws no such failure.", other);
		}
	}

	private Thread aNewThread(Runnable work) {
		if (withoutMemoryForAThread.get()) {
			throw new OutOfMemoryError(TEXT);
		}
		Thread thread = Thread.ofVirtual().unstarted(work);
		threads.add(thread);
		return thread;
	}

	/// The logger of the package, so that each class of the timer can write the line.
	private static Logger loggerOfTheTimer() {
		return (Logger) LoggerFactory.getLogger(DueTenants.class.getPackageName());
	}

	/// Reads the tenant on the thread of the line, as the log pattern of the application does.
	private static final class LinesOfTheTimer extends AppenderBase<ILoggingEvent> {

		private final List<String> tenants = new CopyOnWriteArrayList<>();

		private final List<String> texts = new CopyOnWriteArrayList<>();

		private final List<Level> levels = new CopyOnWriteArrayList<>();

		@Override
		protected void append(ILoggingEvent line) {
			tenants.add(String.valueOf(line.getMDCPropertyMap().get(TenantRunner.MDC_KEY)));
			texts.add(line.getFormattedMessage());
			levels.add(line.getLevel());
		}

	}

}
