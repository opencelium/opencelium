package io.opencelium.core.trigger.cron;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

class CronRuleNightTest {

	private static final List<String> ZONES = List.of("Europe/Berlin", "America/New_York", "Australia/Lord_Howe",
			"Asia/Tashkent");

	private static final LocalDate FIRST_DAY = LocalDate.of(2027, 1, 1);

	private static final LocalDate DAY_AFTER_2_YEARS = LocalDate.of(2029, 1, 1);

	/// Berlin: March 28, 01:00Z, from 02:00 to 03:00. New York: March 14, 07:00Z, from 02:00 to 03:00.
	/// Lord Howe Island: October 3 on its clock, 15:30Z of October 2, from 02:00 to 02:30.
	@ParameterizedTest(name = "{0}: {1}")
	@CsvSource(delimiter = '|', textBlock = """
			Europe/Berlin       | 0 30 2 * * *      | 2027-03-27T12:00:00Z | 2027-03-28T01:00:00Z 2027-03-29T00:30:00Z
			America/New_York    | 0 30 2 * * *      | 2027-03-13T12:00:00Z | 2027-03-14T07:00:00Z 2027-03-15T06:30:00Z
			Australia/Lord_Howe | 0 15 2 * * *      | 2027-10-02T00:00:00Z | 2027-10-02T15:30:00Z 2027-10-03T15:15:00Z
			""")
	void nextTimesGivesTheFirstMomentAfterTheJumpWhenTheClockJumpsOverTheTime(String zone, String rule, Instant after,
			String times) {
		assertThat(nextTimes(rule, zone, after, 2)).isEqualTo(instants(times));
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', textBlock = """
			0 0,15,30 2 * * * | 2027-03-28T01:00:00Z 2027-03-29T00:00:00Z
			0 0 2,3 * * *     | 2027-03-28T01:00:00Z 2027-03-29T00:00:00Z
			0 30 1-3 * * *    | 2027-03-28T00:30:00Z 2027-03-28T01:00:00Z 2027-03-28T01:30:00Z 2027-03-28T23:30:00Z
			* * 2 * * *       | 2027-03-28T01:00:00Z 2027-03-29T00:00:00Z 2027-03-29T00:00:01Z
			""")
	void nextTimesGivesTheMomentAfterTheJumpOnly1TimeWhenMoreThan1TimeIsAtIt(String rule, String times) {
		List<Instant> expected = instants(times);

		assertThat(nextTimes(rule, "Europe/Berlin", Instant.parse("2027-03-27T12:00:00Z"), expected.size()))
			.isEqualTo(expected);
	}

	/// Berlin: October 31, 01:00Z, from 03:00 to 02:00. New York: November 7, 06:00Z, from 02:00 to 01:00.
	/// Lord Howe Island: April 4 on its clock, 15:00Z of April 3, from 02:00 to 01:30.
	@ParameterizedTest(name = "{0}: {1}")
	@CsvSource(delimiter = '|', textBlock = """
			Europe/Berlin       | 0 30 2 * * *     | 2027-10-30T12:00:00Z | 2027-10-31T00:30:00Z 2027-11-01T01:30:00Z
			America/New_York    | 0 30 1 * * *     | 2027-11-06T12:00:00Z | 2027-11-07T05:30:00Z 2027-11-08T06:30:00Z
			Australia/Lord_Howe | 0 45 1 * * *     | 2027-04-03T00:00:00Z | 2027-04-03T14:45:00Z 2027-04-04T15:15:00Z
			Europe/Berlin       | 0 0,30 2,3 * * * | 2027-10-30T12:00:00Z | 2027-10-31T00:00:00Z 2027-10-31T00:30:00Z 2027-10-31T02:00:00Z 2027-10-31T02:30:00Z 2027-11-01T01:00:00Z
			Europe/Berlin       | 0 0 */2 * * *    | 2027-10-30T21:00:00Z | 2027-10-30T22:00:00Z 2027-10-31T00:00:00Z 2027-10-31T03:00:00Z 2027-10-31T05:00:00Z
			Europe/Berlin       | 0 0 0-23 * * *   | 2027-10-30T23:30:00Z | 2027-10-31T00:00:00Z 2027-10-31T02:00:00Z
			""")
	void nextTimesGivesOnlyTheFirstTimeWhenTheClockShowsItTwice(String zone, String rule, Instant after, String times) {
		List<Instant> expected = instants(times);

		assertThat(nextTimes(rule, zone, after, expected.size())).isEqualTo(expected);
	}

	/// The clock of Berlin shows 02:10, 02:30 and 02:10 again at the 3 moments of October 31.
	@ParameterizedTest(name = "after {0}")
	@CsvSource({ "2027-10-31T00:10:00Z, 2027-10-31T00:30:00Z", "2027-10-31T00:30:00Z, 2027-11-01T01:30:00Z",
			"2027-10-31T01:10:00Z, 2027-11-01T01:30:00Z", "2027-03-28T00:59:59Z, 2027-03-28T01:00:00Z",
			"2027-03-28T01:00:00Z, 2027-03-29T00:30:00Z" })
	void nextTimesGivesEachTimeOnly1TimeWhenTheMomentIsInTheNightOfTheChange(Instant after, Instant next) {
		assertThat(nextTimes("0 30 2 * * *", "Europe/Berlin", after, 1)).containsExactly(next);
	}

	/// Havana: Sunday, November 2, 2031, 05:00Z, from 01:00 to 00:00, so the first weekday of the month is the 3rd.
	@ParameterizedTest(name = "{0}: {1} after {2}")
	@CsvSource(delimiter = '|', textBlock = """
			Europe/Berlin       | 0 */30 * * * * | 2027-03-28T00:00:00Z | 2027-03-28T00:30:00Z 2027-03-28T01:00:00Z 2027-03-28T01:30:00Z
			Europe/Berlin       | 0 */30 * * * * | 2027-10-31T00:00:00Z | 2027-10-31T00:30:00Z 2027-10-31T01:00:00Z 2027-10-31T01:30:00Z 2027-10-31T02:00:00Z
			America/New_York    | 0 */30 * * * * | 2027-03-14T06:00:00Z | 2027-03-14T06:30:00Z 2027-03-14T07:00:00Z 2027-03-14T07:30:00Z
			America/New_York    | 0 */30 * * * * | 2027-11-07T05:00:00Z | 2027-11-07T05:30:00Z 2027-11-07T06:00:00Z 2027-11-07T06:30:00Z 2027-11-07T07:00:00Z
			Australia/Lord_Howe | 0 */30 * * * * | 2027-10-02T14:30:00Z | 2027-10-02T15:00:00Z 2027-10-02T15:30:00Z 2027-10-02T16:00:00Z
			Australia/Lord_Howe | 0 */30 * * * * | 2027-04-03T14:00:00Z | 2027-04-03T14:30:00Z 2027-04-03T15:00:00Z 2027-04-03T15:30:00Z
			Europe/Berlin       | 0 0 * * * *    | 2027-03-27T23:30:00Z | 2027-03-28T00:00:00Z 2027-03-28T01:00:00Z 2027-03-28T02:00:00Z
			Europe/Berlin       | 0 0 * * * *    | 2027-10-30T23:30:00Z | 2027-10-31T00:00:00Z 2027-10-31T01:00:00Z 2027-10-31T02:00:00Z
			America/Havana      | 0 0 * 1W * *   | 2031-11-01T12:00:00Z | 2031-11-03T05:00:00Z 2031-11-03T06:00:00Z
			""")
	void nextTimesFollowsTheElapsedTimeWhenTheRuleHasEachHour(String zone, String rule, Instant after, String times) {
		List<Instant> expected = instants(times);

		assertThat(nextTimes(rule, zone, after, expected.size())).isEqualTo(expected);
	}

	/// 2027 and 2028 together have 731 days. A change of the clock takes no time away and gives no additional one.
	@ParameterizedTest(name = "{0}: {1}")
	@MethodSource("rulesOfTheClockInEachZone")
	void eachNextTimeIsLaterAndNoneIsMissingWhenARuleOfTheClockRunsFor2Years(String zone, String rule, int number) {
		assertThat(timesOf2Years(zone, rule).size()).isEqualTo(number);
	}

	static Stream<Arguments> rulesOfTheClockInEachZone() {
		return ZONES.stream()
			.flatMap(zone -> Stream.of(arguments(zone, "0 30 2 * * *", 731), arguments(zone, "0 15 2 * * *", 731),
					arguments(zone, "0 45 1 * * *", 731), arguments(zone, "0 0 0 * * *", 731),
					arguments(zone, "0 15 1,2 * * *", 1_462), arguments(zone, "0 0 */2 * * *", 8_772)));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("zones")
	void eachNextTimeIs30MinutesLaterWhenARuleForEach30MinutesRunsFor2Years(String zone) {
		List<Instant> times = timesOf2Years(zone, "0 */30 * * * *");

		for (int index = 1; index < times.size(); index++) {
			assertThat(times.get(index)).as("the time after %s", times.get(index - 1))
				.isEqualTo(times.get(index - 1).plus(Duration.ofMinutes(30)));
		}
		assertThat(times.size()).isEqualTo(35_088);
	}

	static List<String> zones() {
		return ZONES;
	}

	/// The assertion in the loop also stops a rule that does not go on.
	private static List<Instant> timesOf2Years(String zone, String rule) {
		ZoneId zoneId = ZoneId.of(zone);
		Instant end = DAY_AFTER_2_YEARS.atStartOfDay(zoneId).toInstant();
		List<Instant> times = new ArrayList<>();
		Instant last = FIRST_DAY.atStartOfDay(zoneId).toInstant();
		CronRule parsed = CronRule.parse(rule, zoneId, last).orElseThrow();
		while (last.isBefore(end)) {
			List<Instant> next = parsed.nextTimes(last, 1);
			assertThat(next).as("the time after %s", last).hasSize(1);
			assertThat(next.getFirst()).as("the time after %s", last).isAfter(last);
			last = next.getFirst();
			if (!last.isAfter(end)) {
				times.add(last);
			}
		}
		return times;
	}

	private static List<Instant> nextTimes(String rule, String zone, Instant after, int most) {
		return CronRule.parse(rule, ZoneId.of(zone), after).orElseThrow().nextTimes(after, most);
	}

	private static List<Instant> instants(String times) {
		return Stream.of(times.split(" ")).map(Instant::parse).toList();
	}

}
