package io.opencelium.core.monitoring;

import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;

class RunsOfAScheduleTest {

	private static final Instant NEWEST = Instant.parse("2030-01-02T02:00:00Z");

	@ParameterizedTest(name = "{0}: {1}")
	@CsvSource(delimiter = '|', textBlock = """
			COMPLETED                              | 0
			FAILED                                 | 1
			FAILED FAILED FAILED                   | 3
			FAILED FAILED COMPLETED FAILED         | 2
			COMPLETED FAILED FAILED                | 0
			WAITING FAILED COMPLETED FAILED        | 1
			RUNNING FAILED FAILED COMPLETED        | 2
			FAILED STOPPED FAILED COMPLETED FAILED | 2
			STOPPED                                | 0
			""")
	void ofGivesTheNewestRunAndCountsTheFailedOnesAfterTheLastCompletedOneWhenTheNewestComesFirst(String states,
			int failedInSequence) {
		List<RunOfASchedule> runs = runsWith(List.of(states.split(" ")).stream().map(RunState::valueOf).toList());

		RunsOfASchedule facts = RunsOfASchedule.of(runs);

		assertThat(facts.failedInSequence()).as("the failed runs in sequence").isEqualTo(failedInSequence);
		assertThat(facts.lastRun()).as("the last run").isEqualTo(runs.getFirst());
	}

	@Test
	void ofGives100WhenEachOfThe100NewestRunsFailed() {
		assertThat(RunsOfASchedule.of(runsWith(Collections.nCopies(100, RunState.FAILED))).failedInSequence())
			.isEqualTo(100);
	}

	@Test
	void ofGivesNoLastRunWhenTheScheduleHasNoRun() {
		assertThat(RunsOfASchedule.of(List.of())).isEqualTo(new RunsOfASchedule(null, 0));
	}

	private static List<RunOfASchedule> runsWith(List<RunState> newestFirst) {
		return IntStream.range(0, newestFirst.size())
			.mapToObj(age -> new RunOfASchedule("run-" + age, NEWEST.minusSeconds(age), newestFirst.get(age)))
			.toList();
	}

}
