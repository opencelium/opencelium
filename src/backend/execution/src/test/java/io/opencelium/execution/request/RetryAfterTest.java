package io.opencelium.execution.request;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.regex.Pattern;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RetryAfterTest {

	private static final Instant NOW = Instant.parse("2030-01-02T02:00:00Z");

	private static final Pattern DIGIT = Pattern.compile("\\d");

	/// HTTP has 3 forms of a date. The third one has no time zone and is UTC, and it has 2 spaces before a day with 1
	/// digit.
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', textBlock = """
			0                                 | 0
			3                                 | 3
			3600                              | 3600
			3601                              | 3601
			Wed, 02 Jan 2030 02:00:10 GMT     | 10
			Wednesday, 02-Jan-30 02:00:10 GMT | 10
			Wed Jan  2 02:00:10 2030          | 10
			Sat Jan 12 02:00:00 2030          | 864000
			""")
	void waitFromGivesTheTimeOfTheHeaderWhenTheHeaderHasSecondsOrADate(String header, long seconds) {
		assertEquals(Optional.of(Duration.ofSeconds(seconds)), waitOf(header));
	}

	@ParameterizedTest
	@ValueSource(strings = { "Tue, 01 Jan 2030 02:00:00 GMT", "Tuesday, 01-Jan-30 02:00:00 GMT",
			"Tue Jan  1 02:00:00 2030" })
	void waitFromGivesNoTimeToWaitWhenTheDateIsInThePast(String header) {
		assertEquals(Optional.of(Duration.ZERO), waitOf(header));
	}

	/// The first number is the largest one of a `long`. HTTP has no limit for the digits, so each number is correct.
	@ParameterizedTest
	@ValueSource(strings = { "9223372036854775807", "9223372036854775808", "99999999999999999999999999999999",
			"Fri, 31 Dec 9999 23:59:59 GMT" })
	void waitFromGivesMoreThan3600SecondsWhenTheTimeIsVeryLong(String header) {
		assertTrue(waitOf(header).orElseThrow().compareTo(Duration.ofSeconds(3_600)) > 0);
	}

	@ParameterizedTest
	@ValueSource(strings = { "", " ", "-1", "+3", "3.5", "3 seconds", "soon", "2030-01-02T02:00:10Z",
			"Wed, 45 Jan 2030 02:00:10 GMT" })
	void ofGivesNothingWhenTheHeaderIsIncorrect(String header) {
		assertEquals(Optional.empty(), RetryAfter.of(header));
	}

	/// A log line can show the text of a value, and the time in another form is a value of the external system too.
	@ParameterizedTest
	@ValueSource(strings = { "4711", "Wed, 02 Jan 2030 03:17:43 GMT" })
	void toStringShowsNoPartOfTheTimeWhenTheHeaderIsCorrect(String header) {
		String text = RetryAfter.of(header).orElseThrow().toString();

		assertFalse(DIGIT.matcher(text).find(), "a part of the time in " + text);
	}

	private static Optional<Duration> waitOf(String header) {
		return RetryAfter.of(header).map(time -> time.waitFrom(NOW));
	}

}
