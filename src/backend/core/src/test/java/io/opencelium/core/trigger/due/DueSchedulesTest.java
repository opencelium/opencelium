package io.opencelium.core.trigger.due;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.assertj.core.api.InstanceOfAssertFactories;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Named;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.dao.DataAccessResourceFailureException;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.dispatch.RunStartsForTriggers;
import io.opencelium.core.dispatch.ScheduledStart;
import io.opencelium.core.dispatch.ScheduledStartResult;
import io.opencelium.core.tenant.CurrentTenant;
import io.opencelium.core.tenant.TenantRunnerFixture;
import io.opencelium.core.testsupport.MutableClock;
import io.opencelium.core.trigger.schedule.DueSchedule;
import io.opencelium.core.trigger.schedule.DueScheduleService;
import io.opencelium.core.trigger.schedule.SkippedStart;
import io.opencelium.core.workflow.WorkflowsForTriggers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.entry;
import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willAnswer;
import static org.mockito.Mockito.mock;

@ExtendWith(OutputCaptureExtension.class)
class DueSchedulesTest {

	private static final TenantId TENANT = TenantId.of("acme");

	private static final Instant NOW = Instant.parse("2030-01-02T02:01:00Z");

	private static final String EACH_MINUTE = "0 * * * * *";

	private static final String UTC = "UTC";

	/// The text of an exception can hold a value of a workflow.
	private static final String TEXT = "text-" + UUID.randomUUID();

	private static final Duration LONGEST_WAIT = Duration.ofSeconds(5);

	private final MutableClock clock = new MutableClock(NOW);

	private final CurrentTenant currentTenant = new CurrentTenant();

	private final DueScheduleService schedules = mock(DueScheduleService.class);

	private final WorkflowsForTriggers workflows = mock(WorkflowsForTriggers.class);

	private final Map<String, DueSchedule> stored = new ConcurrentHashMap<>();

	private final List<String> deleted = new CopyOnWriteArrayList<>();

	private final Map<String, List<SkippedStart>> skipped = new ConcurrentHashMap<>();

	private final Map<String, String> timeZones = new ConcurrentHashMap<>();

	private final AtomicInteger failingWrites = new AtomicInteger();

	private final AtomicBoolean paused = new AtomicBoolean();

	private final KeptRuns runs = new KeptRuns();

	private final DueSchedules dueSchedules = new DueSchedules(schedules, workflows, runs,
			TenantRunnerFixture.inTheCloudMode(), clock, Thread.ofVirtual().factory());

	/// Each answer asks for the current tenant, because the real operations fail on a thread without one.
	@BeforeEach
	void keepTheSchedulesInMemory() {
		given(schedules.findDue(any())).willAnswer(call -> {
			currentTenant.get();
			Instant at = call.getArgument(0);
			return stored.values()
				.stream()
				.filter(schedule -> !schedule.nextRunAt().isAfter(at))
				.sorted(Comparator.comparing(DueSchedule::nextRunAt).thenComparing(DueSchedule::key))
				.toList();
		});
		willAnswer(_ -> {
			currentTenant.get();
			return paused.get();
		}).given(schedules).isPaused();
		willAnswer(call -> {
			currentTenant.get();
			keepNextTime(call.getArgument(0), call.getArgument(1));
			return null;
		}).given(schedules).keepNextTime(any(), any());
		willAnswer(call -> {
			currentTenant.get();
			DueSchedule read = call.getArgument(0);
			if (keepNextTime(read, call.getArgument(1))) {
				skipped.computeIfAbsent(read.key(), _ -> new CopyOnWriteArrayList<>()).add(call.getArgument(2));
			}
			return null;
		}).given(schedules).countSkippedStart(any(), any(), any());
		willAnswer(call -> {
			currentTenant.get();
			stored.remove(call.<String>getArgument(0));
			deleted.add(call.getArgument(0));
			return null;
		}).given(schedules).delete(anyString());
		given(workflows.findTimeZones(anyCollection())).willAnswer(call -> {
			currentTenant.get();
			Map<String, String> found = new HashMap<>(timeZones);
			found.keySet().retainAll(call.<Collection<String>>getArgument(0));
			return found;
		});
	}

	/// False when another write changed the schedule after the read.
	private boolean keepNextTime(DueSchedule read, @Nullable Instant nextRunAt) {
		if (failingWrites.getAndUpdate(left -> Math.max(0, left - 1)) > 0) {
			throw new DataAccessResourceFailureException(TEXT);
		}
		return nextRunAt == null ? stored.remove(read.key(), read)
				: stored.replace(read.key(), read,
						new DueSchedule(read.key(), read.workflowKey(), read.name(), read.cron(), nextRunAt));
	}

	/// Berlin changes its clock on March 31, 2030, 01:00Z, and on October 27, 2030, 01:00Z. In the 2 rows of Tashkent,
	/// the next time comes from the time zone before, Berlin.
	@ParameterizedTest(name = "{0} in {1}, {2} at {3}")
	@CsvSource(delimiter = '|', textBlock = """
			0 30 2 * * *   | Europe/Berlin | 2030-01-03T01:30:00Z | 2030-01-03T01:30:00Z     | 2030-01-03T01:30:00Z | 2030-01-04T01:30:00Z
			0 30 2 * * *   | Europe/Berlin | 2030-01-03T01:30:00Z | 2030-01-03T01:30:01.500Z | 2030-01-03T01:30:00Z | 2030-01-04T01:30:00Z
			0 30 2 * * *   | Europe/Berlin | 2030-01-03T01:30:00Z | 2030-01-05T12:00:00Z     | 2030-01-05T01:30:00Z | 2030-01-06T01:30:00Z
			0 30 2 * * *   | Europe/Berlin | 2030-01-03T01:30:00Z | 2030-01-05T01:30:00Z     | 2030-01-05T01:30:00Z | 2030-01-06T01:30:00Z
			0 30 2 * * *   | Europe/Berlin | 2030-03-30T01:30:00Z | 2030-03-31T05:00:00Z     | 2030-03-31T01:00:00Z | 2030-04-01T00:30:00Z
			0 30 2 * * *   | Europe/Berlin | 2030-10-26T00:30:00Z | 2030-10-27T01:40:00Z     | 2030-10-27T00:30:00Z | 2030-10-28T01:30:00Z
			0 */30 * * * * | Europe/Berlin | 2030-10-27T00:00:00Z | 2030-10-27T01:40:00Z     | 2030-10-27T01:30:00Z | 2030-10-27T02:00:00Z
			0 0 0 29 2 *   | UTC           | 2032-02-29T00:00:00Z | 2035-01-01T00:00:00Z     | 2032-02-29T00:00:00Z | 2036-02-29T00:00:00Z
			0 30 2 * * *   | Asia/Tashkent | 2030-01-03T01:30:00Z | 2030-01-03T01:30:00Z     | 2030-01-03T01:30:00Z | 2030-01-03T21:30:00Z
			0 30 2 * * *   | Asia/Tashkent | 2030-01-03T01:30:00Z | 2030-01-03T22:00:00Z     | 2030-01-03T21:30:00Z | 2030-01-04T21:30:00Z
			""")
	void lookStarts1RunForTheLastMissedTimeAndKeepsTheNextTimeWhenTheTimeOfAScheduleCame(String cron, String zone,
			Instant nextRunAt, Instant now, Instant dueAt, Instant next) {
		keep("s-1", zone, cron, nextRunAt);
		clock.set(now);

		dueSchedules.look(TENANT);
		dueSchedules.look(TENANT);

		assertThat(runs.kept).containsExactly(startOf("s-1", dueAt));
		assertThat(nextTimeOf("s-1")).isEqualTo(next);
	}

	/// February 29 is a Sunday in 2032, and then not before 2060.
	@Test
	void lookStartsTheRunAndKeepsNoNextTimeWhenTheRuleHasNoLaterTimeInTheNext10Years() {
		Instant last = Instant.parse("2032-02-29T08:00:00Z");
		keep("s-1", UTC, "0 0 8 29 2 SUN", last);
		clock.set(last);

		dueSchedules.look(TENANT);

		assertThat(runs.kept).containsExactly(startOf("s-1", last));
		assertThat(stored).as("the schedules with a next time").isEmpty();
		assertThat(deleted).as("the deleted schedules").isEmpty();
	}

	@Test
	void lookEndsAfterAShortTimeWhenAScheduleForEachSecondMissedAllTimesOf1Year() {
		keep("s-1", UTC, "* * * * * *", Instant.parse("2030-01-02T02:00:00Z"));
		clock.set(Instant.parse("2031-01-02T02:00:00.500Z"));

		assertTimeoutPreemptively(LONGEST_WAIT, () -> dueSchedules.look(TENANT));

		assertThat(runs.kept).containsExactly(startOf("s-1", Instant.parse("2031-01-02T02:00:00Z")));
		assertThat(nextTimeOf("s-1")).isEqualTo(Instant.parse("2031-01-02T02:00:01Z"));
	}

	@Test
	void theNextLooksStartNoSecondRunAndKeepTheNextTimeWhenItsWriteFailedAfterTheStart(CapturedOutput output) {
		keep("s-1", UTC, EACH_MINUTE, NOW);
		failingWrites.set(2);

		dueSchedules.look(TENANT);
		dueSchedules.look(TENANT);
		assertThat(nextTimeOf("s-1")).as("the next time after the 2 failed writes").isEqualTo(NOW);
		dueSchedules.look(TENANT);

		assertThat(runs.kept).containsExactly(startOf("s-1", NOW));
		assertThat(nextTimeOf("s-1")).isEqualTo(NOW.plusSeconds(60));
		assertOneLogLineAboutTheFailure("s-1", DataAccessResourceFailureException.class, output);
	}

	@ParameterizedTest
	@MethodSource("resultsWithoutANewRun")
	void lookKeepsTheNextTimeAndDoesNotTryTheStartAgainWhenItGivesNoRun(ScheduledStartResult result) {
		keep("s-1", UTC, EACH_MINUTE, NOW);
		runs.results.put("s-1", () -> result);

		dueSchedules.look(TENANT);
		dueSchedules.look(TENANT);

		assertThat(runs.tried).containsExactly(startOf("s-1", NOW));
		assertThat(nextTimeOf("s-1")).isEqualTo(NOW.plusSeconds(60));
		assertThat(deleted).as("the deleted schedules").isEmpty();
	}

	static Stream<ScheduledStartResult> resultsWithoutANewRun() {
		return Stream.of(new ScheduledStartResult.Repeated(), new ScheduledStartResult.Skipped(),
				new ScheduledStartResult.QueueFull());
	}

	@Test
	void lookCountsOnlyTheRefusedStartsAtTheMomentOfTheLookWhenTheDispatchRefuses2Of4StartsAfterTheirTime() {
		Instant moment = NOW.plusSeconds(1);
		clock.set(moment);
		List.of("s-1", "s-2", "s-3", "s-4").forEach(key -> keep(key, UTC, EACH_MINUTE, NOW));
		runs.results.put("s-1", ScheduledStartResult.Skipped::new);
		runs.results.put("s-2", ScheduledStartResult.QueueFull::new);
		runs.results.put("s-3", ScheduledStartResult.Repeated::new);

		dueSchedules.look(TENANT);
		dueSchedules.look(TENANT);

		assertThat(skipped).as("the counted starts")
			.containsOnly(entry("s-1", List.of(new SkippedStart(moment, SkippedStart.Reason.RUN_SKIPPED))),
					entry("s-2", List.of(new SkippedStart(moment, SkippedStart.Reason.TOO_MANY_WAITING))));
		assertThat(runs.tried).as("the times of the cron rule").extracting(ScheduledStart::dueAt).containsOnly(NOW);
		assertThat(stored.values()).extracting(DueSchedule::nextRunAt).containsOnly(NOW.plusSeconds(60));
	}

	@Test
	void lookDeletesOnlyTheScheduleWithoutAWorkflowWhenItsTimeComes() {
		keep("s-1", UTC, EACH_MINUTE, NOW);
		keep("s-2", UTC, EACH_MINUTE, NOW);
		timeZones.remove(workflowOf("s-1"));
		runs.results.put("s-1", ScheduledStartResult.WorkflowNotFound::new);

		dueSchedules.look(TENANT);

		assertThat(deleted).as("the deleted schedules").containsExactly("s-1");
		assertThat(runs.kept).containsExactly(startOf("s-2", NOW));
	}

	@Test
	void aScheduleStarts1LateRunOnlyAfterTheRepairWhenItsTimeZoneWasUnknown(CapturedOutput output) {
		keep("s-1", "Mars/Phobos", EACH_MINUTE, NOW.minusSeconds(60));
		keep("s-2", UTC, EACH_MINUTE, NOW);

		assertTimeoutPreemptively(LONGEST_WAIT, () -> dueSchedules.look(TENANT));
		clock.advance(Duration.ofMinutes(1));
		assertTimeoutPreemptively(LONGEST_WAIT, () -> dueSchedules.look(TENANT));

		assertThat(runs.tried).containsExactly(startOf("s-2", NOW), startOf("s-2", NOW.plusSeconds(60)));
		assertThat(nextTimeOf("s-1")).as("the next time before the repair").isEqualTo(NOW.minusSeconds(60));
		assertThat(linesWith("s-1", output)).as("the log lines about the unknown time zone").hasSize(1);

		timeZones.put(workflowOf("s-1"), UTC);
		dueSchedules.look(TENANT);

		assertThat(runs.kept).filteredOn(run -> run.schedule().equals("s-1"))
			.containsExactly(startOf("s-1", NOW.plusSeconds(60)));
		assertThat(nextTimeOf("s-1")).isEqualTo(NOW.plusSeconds(120));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("failures")
	void lookStartsTheOtherSchedulesAndALaterLookStartsTheFailedOneWhenItsStartFails(Supplier<Throwable> failure,
			CapturedOutput output) {
		keep("s-1", UTC, EACH_MINUTE, NOW.minusSeconds(60));
		keep("s-2", UTC, EACH_MINUTE, NOW);
		runs.failures.put("s-1", failure);

		dueSchedules.look(TENANT);
		dueSchedules.look(TENANT);
		assertThat(runs.kept).as("the runs of the first 2 looks").containsExactly(startOf("s-2", NOW));
		assertThat(nextTimeOf("s-1")).as("the next time after the 2 failed starts").isEqualTo(NOW.minusSeconds(60));
		runs.failures.clear();
		dueSchedules.look(TENANT);

		assertThat(runs.kept).containsExactly(startOf("s-2", NOW), startOf("s-1", NOW));
		assertThat(nextTimeOf("s-1")).isEqualTo(NOW.plusSeconds(60));
		assertOneLogLineAboutTheFailure("s-1", failure.get().getClass(), output);
	}

	static Stream<Named<Supplier<Throwable>>> failures() {
		return Stream.of(Named.of("no database", () -> new DataAccessResourceFailureException(TEXT)),
				Named.of("a full memory", () -> new OutOfMemoryError(TEXT)));
	}

	@Test
	void lookLogsTheFailureAgainWhenTheScheduleStartedBetweenThe2Failures(CapturedOutput output) {
		Supplier<Throwable> failure = () -> new DataAccessResourceFailureException(TEXT);
		keep("s-1", UTC, EACH_MINUTE, NOW);

		runs.failures.put("s-1", failure);
		dueSchedules.look(TENANT);
		runs.failures.clear();
		dueSchedules.look(TENANT);
		assertThat(runs.kept).as("the runs between the 2 failures").containsExactly(startOf("s-1", NOW));
		clock.advance(Duration.ofMinutes(1));
		runs.failures.put("s-1", failure);
		dueSchedules.look(TENANT);

		assertThat(linesWith("s-1", output)).as("the log lines about the 2 failures").hasSize(2);
	}

	@Test
	void lookStarts10SchedulesAtTheSameTimeAndThenTheOthersWhen25SchedulesHaveTheSameTime() {
		List<String> keys = IntStream.range(0, 25).mapToObj(number -> "s-" + number).toList();
		keys.forEach(key -> keep(key, UTC, EACH_MINUTE, NOW));
		runs.hold();

		CompletableFuture<Void> look = CompletableFuture.runAsync(() -> dueSchedules.look(TENANT),
				task -> Thread.ofVirtual().start(task));
		try {
			await().atMost(LONGEST_WAIT).until(() -> runs.open.get() == 10 || look.isDone());
			await().during(Duration.ofMillis(300))
				.atMost(LONGEST_WAIT)
				.untilAsserted(() -> assertThat(runs.open).as("the starts at the same time").hasValue(10));
			assertThat(look).as("the look during its starts").isNotDone();
		}
		finally {
			runs.letGo();
		}

		assertThat(look).succeedsWithin(LONGEST_WAIT);
		assertThat(runs.kept).containsExactlyInAnyOrderElementsOf(
				keys.stream().map(key -> startOf(key, NOW)).toList());
		assertThat(stored.values()).extracting(DueSchedule::nextRunAt).containsOnly(NOW.plusSeconds(60));
	}

	@ParameterizedTest(name = "at {0}")
	@CsvSource({ "2030-01-02T02:01:00Z, 2030-01-02T02:02:00Z", "2030-01-02T02:01:01.500Z, 2030-01-02T02:02:00Z",
			"2030-01-02T02:05:30Z, 2030-01-02T02:06:00Z" })
	void lookTriesNoStartAndCountsNoSkippedStartButKeepsTheNextTimeWhenTheSchedulesArePaused(Instant now,
			Instant next) {
		keep("s-1", UTC, EACH_MINUTE, NOW);
		paused.set(true);
		clock.set(now);

		dueSchedules.look(TENANT);

		assertThat(runs.tried).as("the tried starts").isEmpty();
		assertThat(skipped).as("the counted starts").isEmpty();
		assertThat(nextTimeOf("s-1")).isEqualTo(next);
	}

	@Test
	void lookStarts1RunOnlyAtTheNextTimeWhenThePauseEndsAfterMissedTimes() {
		keep("s-1", UTC, EACH_MINUTE, NOW);
		paused.set(true);
		clock.set(Instant.parse("2030-01-02T02:05:30Z"));
		dueSchedules.look(TENANT);

		paused.set(false);
		dueSchedules.look(TENANT);
		assertThat(runs.tried).as("the tried starts between the end of the pause and the next time").isEmpty();
		clock.set(Instant.parse("2030-01-02T02:06:00Z"));
		dueSchedules.look(TENANT);

		assertThat(runs.kept).containsExactly(startOf("s-1", Instant.parse("2030-01-02T02:06:00Z")));
		assertThat(nextTimeOf("s-1")).isEqualTo(Instant.parse("2030-01-02T02:07:00Z"));
	}

	/// February 29 is a Sunday in 2032, and then not before 2060.
	@Test
	void lookKeepsNoNextTimeAndNoScheduleStaysDueWhenTheLastTimeOfItsRuleComesDuringAPause() {
		Instant last = Instant.parse("2032-02-29T08:00:00Z");
		keep("s-1", UTC, "0 0 8 29 2 SUN", last);
		paused.set(true);
		clock.set(last);

		dueSchedules.look(TENANT);

		assertThat(runs.tried).as("the tried starts").isEmpty();
		assertThat(stored).as("the schedules with a next time").isEmpty();
		assertThat(deleted).as("the deleted schedules").isEmpty();
	}

	@Test
	void lookDeletesOnlyTheScheduleWithoutAWorkflowWhenTheSchedulesArePaused() {
		keep("s-1", UTC, EACH_MINUTE, NOW);
		keep("s-2", UTC, EACH_MINUTE, NOW);
		timeZones.remove(workflowOf("s-1"));
		paused.set(true);

		dueSchedules.look(TENANT);

		assertThat(deleted).as("the deleted schedules").containsExactly("s-1");
		assertThat(runs.tried).as("the tried starts").isEmpty();
		assertThat(nextTimeOf("s-2")).isEqualTo(NOW.plusSeconds(60));
	}

	@Test
	void lookLeavesOnlyTheScheduleWithAnUnknownTimeZoneDueWhenTheSchedulesArePaused() {
		keep("s-1", "Mars/Phobos", EACH_MINUTE, NOW.minusSeconds(60));
		keep("s-2", UTC, EACH_MINUTE, NOW);
		paused.set(true);

		dueSchedules.look(TENANT);

		assertThat(runs.tried).as("the tried starts").isEmpty();
		assertThat(nextTimeOf("s-1")).as("the next time in the unknown time zone").isEqualTo(NOW.minusSeconds(60));
		assertThat(nextTimeOf("s-2")).isEqualTo(NOW.plusSeconds(60));
		assertThat(deleted).as("the deleted schedules").isEmpty();
	}

	private void keep(String key, String zone, String cron, Instant nextRunAt) {
		stored.put(key, new DueSchedule(key, workflowOf(key), nameOf(key), cron, nextRunAt));
		timeZones.put(workflowOf(key), zone);
	}

	private Instant nextTimeOf(String key) {
		assertThat(stored).as("the schedules with a next time").containsKey(key);
		return stored.get(key).nextRunAt();
	}

	private static void assertOneLogLineAboutTheFailure(String key, Class<? extends Throwable> failure,
			CapturedOutput output) {
		assertThat(linesWith(key, output)).as("the log lines about the schedule")
			.singleElement(InstanceOfAssertFactories.STRING)
			.contains(failure.getSimpleName());
		assertThat(output.getAll()).as("the application log").doesNotContain(TEXT);
	}

	private static List<String> linesWith(String key, CapturedOutput output) {
		return output.getAll().lines().filter(line -> line.contains(key)).toList();
	}

	/// Without the key, as the name: a log line with only one of them must not pass for a line with the key.
	private static String workflowOf(String key) {
		return key.replace("s-", "workflow ");
	}

	private static String nameOf(String key) {
		return key.replace("s-", "Schedule ");
	}

	private static ScheduledStart startOf(String key, Instant dueAt) {
		return new ScheduledStart(workflowOf(key), key, nameOf(key), dueAt);
	}

	/// Keeps only 1 run for a schedule and a time, as the run records do.
	private final class KeptRuns implements RunStartsForTriggers {

		private final List<ScheduledStart> kept = new ArrayList<>();

		private final List<ScheduledStart> tried = new CopyOnWriteArrayList<>();

		private final Map<String, Supplier<ScheduledStartResult>> results = new ConcurrentHashMap<>();

		private final Map<String, Supplier<Throwable>> failures = new ConcurrentHashMap<>();

		private final AtomicInteger open = new AtomicInteger();

		private volatile CountDownLatch gate = new CountDownLatch(0);

		@Override
		public ScheduledStartResult start(ScheduledStart start) {
			currentTenant.get();
			tried.add(start);
			awaitTheGate();
			if (failures.containsKey(start.schedule())) {
				switch (failures.get(start.schedule()).get()) {
					case RuntimeException failure -> throw failure;
					case Error failure -> throw failure;
					case Throwable other -> throw new IllegalArgumentException("A start throws no such failure.", other);
				}
			}
			if (results.containsKey(start.schedule())) {
				return results.get(start.schedule()).get();
			}
			return keep(start);
		}

		private synchronized ScheduledStartResult keep(ScheduledStart start) {
			if (kept.contains(start)) {
				return new ScheduledStartResult.Repeated();
			}
			kept.add(start);
			return new ScheduledStartResult.Started();
		}

		private void awaitTheGate() {
			open.incrementAndGet();
			try {
				assertThat(gate.await(30, TimeUnit.SECONDS)).as("the end of the hold").isTrue();
			}
			catch (InterruptedException interrupted) {
				throw new IllegalStateException("The held start was interrupted.", interrupted);
			}
			finally {
				open.decrementAndGet();
			}
		}

		private void hold() {
			gate = new CountDownLatch(1);
		}

		private void letGo() {
			gate.countDown();
		}

	}

}
