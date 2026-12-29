package io.opencelium.core.trigger.cron;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

class CronRuleTest {

	/// A Friday, and the start of a month and of a year.
	private static final Instant START = Instant.parse("2027-01-01T00:00:00Z");

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', textBlock = """
			0 0 8 * * *       | 2027-01-01 2027-01-02 2027-01-03 2027-01-04 2027-01-05
			0 0 8 ? * ?       | 2027-01-01 2027-01-02 2027-01-03 2027-01-04 2027-01-05
			0 0 8 10 * *      | 2027-01-10 2027-02-10 2027-03-10 2027-04-10 2027-05-10
			0 0 8 */10 * *    | 2027-01-01 2027-01-11 2027-01-21 2027-01-31 2027-02-01
			0 0 8 31 * *      | 2027-01-31 2027-03-31 2027-05-31 2027-07-31 2027-08-31
			0 0 8 1 */3 *     | 2027-01-01 2027-04-01 2027-07-01 2027-10-01 2028-01-01
			0 0 8 1 JAN,jul * | 2027-01-01 2027-07-01 2028-01-01 2028-07-01 2029-01-01
			0 0 8 10-12 3 *   | 2027-03-10 2027-03-11 2027-03-12 2028-03-10 2028-03-11
			0 0 8 L * ?       | 2027-01-31 2027-02-28 2027-03-31 2027-04-30 2027-05-31
			0 0 8 L-1 * ?     | 2027-01-30 2027-02-27 2027-03-30 2027-04-29 2027-05-30
			0 0 8 L-27 * ?    | 2027-01-04 2027-02-01 2027-03-04 2027-04-03 2027-05-04
			0 0 8 LW * ?      | 2027-01-29 2027-02-26 2027-03-31 2027-04-30 2027-05-31
			0 0 8 15W * ?     | 2027-01-15 2027-02-15 2027-03-15 2027-04-15 2027-05-14
			0 0 8 27W * ?     | 2027-01-27 2027-02-26 2027-03-26 2027-04-27 2027-05-27
			0 0 8 * * 1-5     | 2027-01-01 2027-01-04 2027-01-05 2027-01-06 2027-01-07
			0 0 8 * * MON-FRI | 2027-01-01 2027-01-04 2027-01-05 2027-01-06 2027-01-07
			0 0 8 * * mon-fri | 2027-01-01 2027-01-04 2027-01-05 2027-01-06 2027-01-07
			0 0 8 * * 2,THU   | 2027-01-05 2027-01-07 2027-01-12 2027-01-14 2027-01-19
			0 0 8 ? * 5L      | 2027-01-29 2027-02-26 2027-03-26 2027-04-30 2027-05-28
			0 0 8 ? * TUE#2   | 2027-01-12 2027-02-09 2027-03-09 2027-04-13 2027-05-11
			0 0 8 ? * FRI#5   | 2027-01-29 2027-04-30 2027-07-30 2027-10-29 2027-12-31
			""")
	void nextTimesGivesTheDaysOfTheRuleWhenAFieldHasEachForm(String rule, String days) {
		assertThat(nextTimes(rule, ZoneOffset.UTC, START, 5)).isEqualTo(at8(days));
	}

	/// The usual cron rule accepts each of the 2 days, and then 2027-01-01, a Friday, comes first.
	@Test
	void nextTimesGivesOnlyEachFridayThe13thWhenTheRuleHasTheTwoDayFields() {
		assertThat(nextTimes("0 0 8 13 * FRI", ZoneOffset.UTC, START, 5))
			.isEqualTo(at8("2027-08-13 2028-10-13 2029-04-13 2029-07-13 2030-09-13"));
	}

	@ParameterizedTest(name = "{0} is {1}")
	@CsvSource({ "0, SUN, 2027-01-03", "1, MON, 2027-01-04", "2, TUE, 2027-01-05", "3, WED, 2027-01-06",
			"4, THU, 2027-01-07", "5, FRI, 2027-01-01", "6, SAT, 2027-01-02", "7, SUN, 2027-01-03" })
	void nextTimesGivesTheSameDayWhenTheDayOfTheWeekIsANumberOrAName(String number, String name, String day) {
		assertThat(nextTimes("0 0 8 * * " + number, ZoneOffset.UTC, START, 1)).as("the number").isEqualTo(at8(day));
		assertThat(nextTimes("0 0 8 * * " + name, ZoneOffset.UTC, START, 1)).as("the name").isEqualTo(at8(day));
	}

	@ParameterizedTest(name = "{0} is {1}")
	@CsvSource({ "1, JAN", "2, FEB", "3, MAR", "4, APR", "5, MAY", "6, JUN", "7, JUL", "8, AUG", "9, SEP", "10, OCT",
			"11, NOV", "12, DEC" })
	void nextTimesGivesTheSameMonthWhenTheMonthIsANumberOrAName(int number, String name) {
		List<Instant> second = List.of(LocalDate.of(2027, number, 2).atTime(8, 0).toInstant(ZoneOffset.UTC));

		assertThat(nextTimes("0 0 8 2 " + number + " *", ZoneOffset.UTC, START, 1)).as("the number").isEqualTo(second);
		assertThat(nextTimes("0 0 8 2 " + name + " *", ZoneOffset.UTC, START, 1)).as("the name").isEqualTo(second);
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', textBlock = """
			15 * * * * *       | 2027-01-01T00:00:15Z 2027-01-01T00:01:15Z 2027-01-01T00:02:15Z
			*/20 * * * * *     | 2027-01-01T00:00:20Z 2027-01-01T00:00:40Z 2027-01-01T00:01:00Z
			0 5,35 9 * * *     | 2027-01-01T09:05:00Z 2027-01-01T09:35:00Z 2027-01-02T09:05:00Z
			0 0 9-10 * * *     | 2027-01-01T09:00:00Z 2027-01-01T10:00:00Z 2027-01-02T09:00:00Z
			30 10-40/15 6 * * * | 2027-01-01T06:10:30Z 2027-01-01T06:25:30Z 2027-01-01T06:40:30Z
			0 0 */12 * * *     | 2027-01-01T12:00:00Z 2027-01-02T00:00:00Z 2027-01-02T12:00:00Z
			""")
	void nextTimesGivesTheTimesOfTheDayWhenTheRuleHasSecondsMinutesAndHours(String rule, String times) {
		assertThat(nextTimes(rule, ZoneOffset.UTC, START, 3)).isEqualTo(instants(times));
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource({ "Europe/Berlin, 2027-01-05T01:30:00Z", "America/New_York, 2027-01-05T07:30:00Z",
			"Asia/Tashkent, 2027-01-04T21:30:00Z", "UTC, 2027-01-05T02:30:00Z", "GMT+01:00, 2027-01-05T01:30:00Z" })
	void nextTimesGivesTheTimeOnTheClockOfTheZoneWhenTheZoneIsNotUtc(String zone, Instant first) {
		assertThat(nextTimes("0 30 2 * * *", ZoneId.of(zone), Instant.parse("2027-01-04T10:00:00Z"), 1))
			.containsExactly(first);
	}

	@ParameterizedTest(name = "after {0}")
	@CsvSource({ "2027-01-04T07:59:59.999999999Z, 2027-01-04T08:00:00Z", "2027-01-04T08:00:00Z, 2027-01-05T08:00:00Z",
			"2027-01-04T08:00:00.000000001Z, 2027-01-05T08:00:00Z" })
	void nextTimesGivesOnlyLaterTimesWhenTheMomentIsNearATimeOfTheRule(Instant after, Instant first) {
		assertThat(nextTimes("0 0 8 * * *", ZoneOffset.UTC, after, 1)).containsExactly(first);
	}

	@Test
	void nextTimesGivesFewerTimesWhenTheNext10YearsHaveOnly3() {
		assertThat(nextTimes("0 0 8 29 2 *", ZoneOffset.UTC, START, 5))
			.isEqualTo(at8("2028-02-29 2032-02-29 2036-02-29"));
	}

	/// Between 2017 and 2071, only the February 29 of 2044 is a Monday.
	@ParameterizedTest(name = "at {0}: {1}")
	@CsvSource({ "2034-02-28T12:00:00Z, false", "2034-03-01T12:00:00Z, true" })
	void parseGivesTheRuleOnlyWhenItHasATimeInTheNext10Years(Instant now, boolean correct) {
		assertThat(CronRule.parse("0 0 8 29 2 MON", ZoneOffset.UTC, now).isPresent()).isEqualTo(correct);
	}

	@ParameterizedTest(name = "after {0}: {1}")
	@CsvSource({ "2034-02-28T12:00:00Z, 0", "2034-03-01T12:00:00Z, 1", "2044-02-29T08:00:00Z, 0" })
	void nextTimesGivesATimeOnlyWhenItIsInThe10YearsAfterTheMoment(Instant after, int number) {
		CronRule rule = CronRule.parse("0 0 8 29 2 MON", ZoneOffset.UTC, Instant.parse("2034-03-01T12:00:00Z"))
			.orElseThrow();

		assertThat(rule.nextTimes(after, 5)).isEqualTo(at8("2044-02-29").subList(0, number));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "0 0 8 30 2 *", "0 0 8 31 4,6,9,11 *", "0 0 8 ? * MON#6" })
	void parseGivesNothingWhenNoYearHasTheDayOfTheRule(String text) {
		assertThat(parse(text)).isEmpty();
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "", " ", "each night", "0 30 2 * *", "0 30 2 * * * 2027", "@daily", " @daily ", "@DAILY",
			"@midnight", "@hourly", "@weekly", "@monthly", "@yearly", "@annually" })
	void parseGivesNothingWhenTheRuleDoesNotHave6Fields(String text) {
		assertThat(parse(text)).isEmpty();
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "60 0 8 * * *", "0 60 8 * * *", "0 0 24 * * *", "0 0 8 0 * *", "0 0 8 32 * *",
			"0 0 8 1 0 *", "0 0 8 1 13 *", "0 0 8 * * 8", "-1 0 8 * * *", "0 0 8-24 * * *", "0 */0 8 * * *",
			"0 0 8, * * *", "0 0 x * * *", "0 0 8 * * DAY", "0 0 8 * * JAN", "0 0 8 1 MON *", "0 0 8 +5 * *" })
	void parseGivesNothingWhenAFieldHasAnIncorrectValue(String text) {
		assertThat(parse(text)).isEmpty();
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "? 0 8 * * *", "0 ? 8 * * *", "0 0 ? * * *", "0 0 8 * ? *", "0 0 L * * *", "0 0 8 * L *",
			"0 0 8 * * 1W", "0 0 8 1#2 * *", "0 0 8 ? * L" })
	void parseGivesNothingWhenASignIsInAFieldThatDoesNotAcceptIt(String text) {
		assertThat(parse(text)).isEmpty();
	}

	/// The parser of Spring accepts each of these texts and gives wrong times for it, also a time that is not later.
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "0 0 8 L-28 * *", "0 0 8 L-40 * *", "0 5/2147483647 8 * * *", "0 0 8 1 JANFEB *",
			"0 0 8 ? * MON#53", "0 0 8 28W * *", "0 0 8 31W * *", "0 0 8 1,30W * *" })
	void parseGivesNothingWhenTheParserOfSpringGivesWrongTimes(String text) {
		assertThat(parse(text)).isEmpty();
	}

	@Test
	void parseGivesTheRuleOnlyWhenItHasAtMost500Characters() {
		String rule = "0 0 8 * * ";
		String largest = rule + "1,".repeat((CronRule.MAX_LENGTH - rule.length()) / 2 - 1) + "01";

		assertThat(largest).hasSize(500);
		assertThat(parse(largest)).as("500 characters").isPresent();
		assertThat(parse(largest + " ")).as("501 characters").isEmpty();
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "0 0 8 * * 1%s", "1%s 0 8 * * *" })
	void parseGivesTheRuleWhenTheListIsLongAndTheStackOfTheThreadIsSmall(String form) throws InterruptedException {
		String text = form.formatted(",1".repeat(240));
		AtomicReference<Optional<CronRule>> rule = new AtomicReference<>();
		Thread thread = new Thread(null, () -> rule.set(parse(text)), "small-stack", 256 * 1024);

		thread.start();
		thread.join();

		assertThat(rule.get()).as("the result, which is null after an error").isPresent();
	}

	/// 2027-05-01 is a Saturday, so the first weekday of that month is Monday the 3rd.
	@ParameterizedTest(name = "after {0}")
	@CsvSource({ "2027-05-01T05:00:00Z, 2027-05-03T08:00:00Z", "2027-05-02T05:00:00Z, 2027-05-03T08:00:00Z",
			"2027-05-03T08:00:00Z, 2027-06-01T08:00:00Z" })
	void nextTimesGivesTheFirstWeekdayOfTheMonthWhenTheMonthStartsOnAWeekend(Instant after, Instant first) {
		assertThat(nextTimes("0 0 8 1W * *", ZoneOffset.UTC, after, 1)).containsExactly(first);
	}

	/// The 1st of May 2027 and of September 2029 is a Saturday.
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', textBlock = """
			0 0 8 1,1W * *      | 2027-05-01T08:00:00Z | 2027-05-03 2027-06-01
			0 0 8 */10,01W * *  | 2027-05-01T08:00:00Z | 2027-05-03 2027-05-11
			0 0 8 1W 5 *        | 2027-04-30T08:00:00Z | 2027-05-03 2028-05-01
			0 0 8 */24,1W * 0,1 | 2029-07-13T08:00:00Z | 2029-09-03 2029-10-01
			0 0 8 1W * 2-5      | 2027-05-01T08:00:00Z | 2027-06-01 2027-07-01
			0 0 8 11W,2 * *     | 2027-05-02T08:00:00Z | 2027-05-11 2027-06-02
			""")
	void nextTimesGivesMondayThe3rdOnlyWhenTheOtherFieldsAlsoAcceptIt(String rule, Instant after, String days) {
		assertThat(nextTimes(rule, ZoneOffset.UTC, after, 2)).isEqualTo(at8(days));
	}

	private static Optional<CronRule> parse(String text) {
		return CronRule.parse(text, ZoneOffset.UTC, START);
	}

	private static List<Instant> nextTimes(String rule, ZoneId zone, Instant after, int most) {
		return CronRule.parse(rule, zone, after).orElseThrow().nextTimes(after, most);
	}

	private static List<Instant> at8(String days) {
		return Stream.of(days.split(" "))
			.map(day -> LocalDate.parse(day).atTime(LocalTime.of(8, 0)).toInstant(ZoneOffset.UTC))
			.toList();
	}

	private static List<Instant> instants(String times) {
		return Stream.of(times.split(" ")).map(Instant::parse).toList();
	}

}
