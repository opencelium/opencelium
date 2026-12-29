package io.opencelium.core.trigger.due;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.dispatch.ScheduledStartResult;
import io.opencelium.core.tenant.TenantRunnerFixture;
import io.opencelium.core.testsupport.MutableClock;
import io.opencelium.core.trigger.schedule.DueSchedule;
import io.opencelium.core.trigger.schedule.DueScheduleService;
import io.opencelium.core.workflow.WorkflowsForTriggers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willAnswer;
import static org.mockito.Mockito.mock;

class DueSchedulesEachSecondTest {

	private static final TenantId TENANT = TenantId.of("acme");

	private static final String FIRST_TIME = "2030-01-02T02:00:00Z";

	private final MutableClock clock = new MutableClock(Instant.parse(FIRST_TIME));

	private final DueScheduleService schedules = mock(DueScheduleService.class);

	private final WorkflowsForTriggers workflows = mock(WorkflowsForTriggers.class);

	private final AtomicReference<DueSchedule> stored = new AtomicReference<>(
			new DueSchedule("s-1", "w-1", "Each second", "* * * * * *", Instant.parse(FIRST_TIME)));

	private final List<Instant> dueTimes = new CopyOnWriteArrayList<>();

	private final DueSchedules dueSchedules = new DueSchedules(schedules, workflows, start -> {
		dueTimes.add(start.dueAt());
		return new ScheduledStartResult.Started();
	}, TenantRunnerFixture.inTheCloudMode(), clock, Thread.ofVirtual().factory());

	@BeforeEach
	void keepTheScheduleInMemory() {
		given(schedules.findDue(any())).willAnswer(call -> Stream.of(stored.get())
			.filter(schedule -> !schedule.nextRunAt().isAfter(call.getArgument(0)))
			.toList());
		willAnswer(call -> {
			DueSchedule read = call.getArgument(0);
			stored.compareAndSet(read, new DueSchedule(read.key(), read.workflowKey(), read.name(), read.cron(),
					call.getArgument(1)));
			return null;
		}).given(schedules).keepNextTime(any(), any());
		given(workflows.findTimeZones(anyCollection())).willReturn(Map.of("w-1", "UTC"));
	}

	/// In the first row, the second look comes 3 ms late, and 2 times passed since the first one. In the last row, core
	/// did not run for 6 seconds.
	@ParameterizedTest(name = "looks at the seconds {0}")
	@CsvSource({ "0.999 2.002 3.002 4.002, 0 1 2 3", "0.020 1.020 2.020 3.020, 0 1 2 3",
			"0.500 1.500 3.400 3.500 4.500, 0 1 2 3 4", "0.500 6.500 7.500, 0 6 7" })
	void looksStart1RunForEachSecondAndOnly1ForADowntimeWhenTheyComeLate(String looks, String secondsOfTheRuns) {
		for (String look : looks.split(" ")) {
			clock.set(atSecond(look));
			dueSchedules.look(TENANT);
		}

		assertThat(dueTimes).as("the times of the runs")
			.containsExactlyElementsOf(
					Stream.of(secondsOfTheRuns.split(" ")).map(DueSchedulesEachSecondTest::atSecond).toList());
	}

	private static Instant atSecond(String second) {
		return Instant.parse(FIRST_TIME).plusMillis(Math.round(Double.parseDouble(second) * 1_000));
	}

}
