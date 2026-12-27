package io.opencelium.execution.script.quickjs;

import java.time.Duration;
import java.time.ZoneId;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;

import io.opencelium.execution.script.PreparedScript;
import io.opencelium.execution.script.RunScriptEngine;
import io.opencelium.execution.script.ScriptLimits;
import io.opencelium.execution.script.ScriptOutcome;
import io.opencelium.execution.script.ScriptPreparation;
import io.opencelium.execution.script.WaitBudget;

import static io.opencelium.execution.testsupport.fixture.JsonFixture.inputsOf;
import static io.opencelium.execution.testsupport.fixture.JsonFixture.valueOf;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * {@code Date} in a script follows the JavaScript standard with the time zone of the workflow:
 * <ul>
 * <li>Each function without {@code UTC} in its name reads, changes or writes the local time, also with the summer time. The
 * JSON form and {@code toISOString} use UTC.</li>
 * <li>A local time that occurs 2 times is the first one. A local time that never occurs moves forward by the length of the
 * gap.</li>
 * <li>A text with only a date in the ISO form is in UTC. Each other text without an offset is a local time.</li>
 * <li>The names of time zones in a text are free, because the standard does not give them. So the tests cut them off.</li>
 * </ul>
 * Each expected value is the result of the same code in Node.js with the same time zone. Only the language and the time zone
 * in a call have an effect there. The tests use only the contract of the script engine, so another script engine must pass
 * them too.
 */
@Timeout(60)
class QuickJsDateTest {

	/** The limits are far above the time and the memory that each code here needs. */
	private static final ScriptLimits LIMITS = new ScriptLimits(30, 64);

	private static final String BERLIN = "Europe/Berlin";

	@AutoClose
	private static final RunScriptEngine ENGINE = new QuickJsScriptEngine();

	/**
	 * The rows have the summer time in the north and in the south, a summer time of 30 minutes, the second before a change
	 * and the second of the change, a day that a country left out, old offsets with seconds, and an offset without a name,
	 * which a host can have as its time zone.
	 */
	@ParameterizedTest(name = "{1} in {0}")
	@CsvSource({ "Europe/Berlin, 2030-01-15T07:00:00Z, 2030-01-15 08:00:00",
			"Europe/Berlin, 2030-07-15T07:00:00Z, 2030-07-15 09:00:00",
			"Europe/Berlin, 2030-12-31T23:30:00Z, 2031-01-01 00:30:00",
			"Europe/Berlin, 2030-03-31T00:59:59Z, 2030-03-31 01:59:59",
			"Europe/Berlin, 2030-03-31T01:00:00Z, 2030-03-31 03:00:00",
			"Europe/Berlin, 2030-10-27T00:59:59Z, 2030-10-27 02:59:59",
			"Europe/Berlin, 2030-10-27T01:00:00Z, 2030-10-27 02:00:00",
			"Europe/Berlin, 1890-01-15T07:00:00Z, 1890-01-15 07:53:28",
			"Europe/Berlin, 1945-06-15T07:00:00Z, 1945-06-15 10:00:00",
			"Europe/Berlin, 1975-07-15T07:00:00Z, 1975-07-15 08:00:00",
			"Europe/Berlin, 2500-07-15T07:00:00Z, 2500-07-15 09:00:00",
			"UTC, 2030-07-15T07:00:00Z, 2030-07-15 07:00:00", "GMT+01:00, 2030-07-15T07:00:00Z, 2030-07-15 08:00:00",
			"Asia/Tashkent, 2030-07-15T07:00:00Z, 2030-07-15 12:00:00",
			"Asia/Kolkata, 2030-07-15T07:00:00Z, 2030-07-15 12:30:00",
			"America/New_York, 2030-01-15T02:00:00Z, 2030-01-14 21:00:00",
			"America/New_York, 2030-07-15T02:00:00Z, 2030-07-14 22:00:00",
			"Australia/Sydney, 2030-01-15T07:00:00Z, 2030-01-15 18:00:00",
			"Australia/Sydney, 2030-07-15T07:00:00Z, 2030-07-15 17:00:00",
			"Australia/Lord_Howe, 2030-01-15T07:00:00Z, 2030-01-15 18:00:00",
			"Australia/Lord_Howe, 2030-07-15T07:00:00Z, 2030-07-15 17:30:00",
			"Pacific/Apia, 2011-12-30T09:59:59Z, 2011-12-29 23:59:59",
			"Pacific/Apia, 2011-12-30T10:00:00Z, 2011-12-31 00:00:00" })
	void runGivesTheLocalTimeWhenTheCodeReadsATimeInUtc(String timeZone, String utc, String local) {
		assertEquals(local, resultOf(timeZone, """
				const date = new Date('UTC');
				const two = number => String(number).padStart(2, '0');
				return date.getFullYear() + '-' + two(date.getMonth() + 1) + '-' + two(date.getDate()) + ' '
				    + two(date.getHours()) + ':' + two(date.getMinutes()) + ':' + two(date.getSeconds());"""
			.replace("UTC", utc)));
	}

	/** In Berlin, the time is already in the next year. The last value of the first list is the number of minutes to UTC. */
	@Test
	void runGivesEachPartOfTheLocalTimeAndOfUtcWhenTheCodeCallsEachReadFunction() {
		assertResult("[ [2031, 0, 1, 3, 0, 30, 15, 250, 131, -60], [2030, 11, 31, 2, 23, 30, 15, 250], true ]",
				resultOf(BERLIN, """
						const date = new Date('2030-12-31T23:30:15.250Z');
						return [
						  [date.getFullYear(), date.getMonth(), date.getDate(), date.getDay(), date.getHours(),
						   date.getMinutes(), date.getSeconds(), date.getMilliseconds(), date.getYear(),
						   date.getTimezoneOffset()],
						  [date.getUTCFullYear(), date.getUTCMonth(), date.getUTCDate(), date.getUTCDay(), date.getUTCHours(),
						   date.getUTCMinutes(), date.getUTCSeconds(), date.getUTCMilliseconds()],
						  date.getTime() === date.valueOf()];"""));
	}

	/** Each row: the values for {@code new Date}, and the date in UTC, or {@code null} for an invalid date. */
	@ParameterizedTest(name = "new Date({0})")
	@CsvSource(delimiter = '|', quoteCharacter = '`', nullValues = "null", value = {
			"2030, 0, 15, 8 | 2030-01-15T07:00:00.000Z",
			"2030, 6, 15, 8, 30, 15, 250 | 2030-07-15T06:30:15.250Z", "2030, 6 | 2030-06-30T22:00:00.000Z",
			"2030, 0, 15, 8, 0, 0, 0, 99 | 2030-01-15T07:00:00.000Z", "'2030', '0', '15', '8' | 2030-01-15T07:00:00.000Z",
			"2030.9, 0.9, 15.9, 8.9 | 2030-01-15T07:00:00.000Z", "2030, 0, 15, 8, null | 2030-01-15T07:00:00.000Z",
			"99, 0, 15, 8 | 1999-01-15T07:00:00.000Z", "0, 0, 15, 8 | 1900-01-15T07:00:00.000Z",
			"100, 0, 15, 8 | 0100-01-15T07:06:32.000Z", "-1, 0, 15, 8 | -000001-01-15T07:06:32.000Z",
			"2030, 12, 15, 8 | 2031-01-15T07:00:00.000Z", "2030, -1, 15, 8 | 2029-12-15T07:00:00.000Z",
			"2030, 0, 0, 8 | 2029-12-31T07:00:00.000Z", "2030, 5, 31, 8 | 2030-07-01T06:00:00.000Z",
			"2030, 0, 15, 32 | 2030-01-16T07:00:00.000Z", "2030, 0, 15, 8, -30 | 2030-01-15T06:30:00.000Z",
			"2030, 0, 15, 24 * 181 + 8 | 2030-07-15T06:00:00.000Z", "2030, NaN | null", "2030, 0, 15, undefined | null",
			"2030, 'July' | null", "Infinity, 0 | null", "1e300, 0 | null" })
	void runMakesADateFromItsLocalPartsWhenTheCodeGivesNumbers(String parts, String utc) {
		assertEquals(utc, resultOf(BERLIN, "return new Date(" + parts + ");"));
	}

	/**
	 * Each row: a date in UTC, a call that changes it, and the date after the call. In Berlin, the first date is 08:00 in
	 * January. For each function with {@code UTC} in its name, the function for the local time would give another date. The
	 * code also examines that the call gives the new time.
	 */
	@ParameterizedTest(name = "{1} of {0}")
	@CsvSource(delimiter = '|', nullValues = "null", value = {
			"2030-01-15T07:00Z | setHours(9) | 2030-01-15T08:00:00.000Z",
			"2030-01-15T07:00Z | setHours(9, 30, 15, 250) | 2030-01-15T08:30:15.250Z",
			"2030-01-15T07:00Z | setHours(-1) | 2030-01-14T22:00:00.000Z",
			"2030-01-15T07:00Z | setMinutes(90) | 2030-01-15T08:30:00.000Z",
			"2030-01-15T07:00Z | setMinutes(5, 6, 7) | 2030-01-15T07:05:06.007Z",
			"2030-01-15T07:00Z | setSeconds(-1) | 2030-01-15T06:59:59.000Z",
			"2030-01-15T07:00Z | setSeconds(5, 6) | 2030-01-15T07:00:05.006Z",
			"2030-01-15T07:00Z | setMilliseconds(1500) | 2030-01-15T07:00:01.500Z",
			"2030-01-15T07:00Z | setDate(0) | 2029-12-31T07:00:00.000Z",
			"2030-01-15T07:00Z | setDate(15 + 181) | 2030-07-15T06:00:00.000Z",
			"2030-01-15T07:00Z | setMonth(6) | 2030-07-15T06:00:00.000Z",
			"2030-01-15T07:00Z | setMonth(6, 32) | 2030-08-01T06:00:00.000Z",
			"2030-01-15T07:00Z | setFullYear(2031) | 2031-01-15T07:00:00.000Z",
			"2030-01-15T07:00Z | setFullYear(2031, 6, 1) | 2031-07-01T06:00:00.000Z",
			"2030-01-15T07:00Z | setFullYear(99) | 0099-01-15T07:06:32.000Z",
			"2030-01-15T07:00Z | setYear(99) | 1999-01-15T07:00:00.000Z",
			"2030-01-15T07:00Z | setTime(0) | 1970-01-01T00:00:00.000Z",
			"2030-01-15T07:00Z | setUTCHours(9) | 2030-01-15T09:00:00.000Z",
			"2030-01-15T07:00Z | setUTCMonth(6) | 2030-07-15T07:00:00.000Z",
			"2030-12-31T23:30Z | setUTCDate(2) | 2030-12-02T23:30:00.000Z",
			"2030-12-31T23:30Z | setUTCFullYear(2031) | 2031-12-31T23:30:00.000Z",
			"2030-12-31T23:30Z | setUTCFullYear(2031, 6, 1) | 2031-07-01T23:30:00.000Z",
			"1890-01-15T07:00Z | setUTCMinutes(5) | 1890-01-15T07:05:00.000Z",
			"1890-01-15T07:00Z | setUTCSeconds(5) | 1890-01-15T07:00:05.000Z",
			"2030-10-27T01:30Z | setUTCMilliseconds(250) | 2030-10-27T01:30:00.250Z",
			"2030-12-31T23:30Z | setMonth(6) | 2031-06-30T22:30:00.000Z",
			"2030-12-31T23:30Z | setDate(2) | 2031-01-01T23:30:00.000Z",
			"2030-03-30T01:30Z | setDate(31) | 2030-03-31T01:30:00.000Z",
			"2030-10-27T01:30Z | setMinutes(45) | 2030-10-27T00:45:00.000Z", "2030-01-15T07:00Z | setHours() | null",
			"2030-01-15T07:00Z | setHours(9, undefined) | null", "2030-01-15T07:00Z | setDate(1e300) | null",
			"2030-01-15T07:00Z | setUTCDate(NaN) | null", "2030-01-15T07:00Z | setUTCFullYear(NaN) | null",
			"2030-01-15T07:00Z | setUTCHours(9, undefined) | null", "2030-01-15T07:00Z | setUTCMilliseconds(NaN) | null",
			"2030-01-15T07:00Z | setUTCMinutes(NaN) | null", "2030-01-15T07:00Z | setUTCMonth(NaN) | null",
			"2030-01-15T07:00Z | setUTCSeconds(NaN) | null", "2030-01-15T07:00Z | setFullYear() | null",
			"no date | setHours(9) | null", "no date | setMonth(6) | null",
			"no date | setFullYear(2030) | 2029-12-31T23:00:00.000Z" })
	void runChangesTheLocalTimeWhenTheCodeCallsASetFunction(String before, String call, String after) {
		assertEquals(after, resultOf(BERLIN, """
				const date = new Date('BEFORE');
				const time = date.CALL;
				return Object.is(time, date.getTime()) ? date : 'another time: ' + time;""".replace("BEFORE", before)
			.replace("CALL", call)));
	}

	/**
	 * Each row: the time zone, a local time, and the time in UTC. The local time comes from a text, from its parts and from
	 * a change of another date. Each of the 3 ways gives the same time.
	 */
	@ParameterizedTest(name = "{1} in {0}")
	@CsvSource({ "Europe/Berlin, 2030-03-31T01:59, 2030-03-31T00:59:00.000Z",
			"Europe/Berlin, 2030-03-31T02:00, 2030-03-31T01:00:00.000Z",
			"Europe/Berlin, 2030-03-31T02:30, 2030-03-31T01:30:00.000Z",
			"Europe/Berlin, 2030-03-31T03:00, 2030-03-31T01:00:00.000Z",
			"Europe/Berlin, 2030-10-27T01:59, 2030-10-26T23:59:00.000Z",
			"Europe/Berlin, 2030-10-27T02:00, 2030-10-27T00:00:00.000Z",
			"Europe/Berlin, 2030-10-27T02:30, 2030-10-27T00:30:00.000Z",
			"Europe/Berlin, 2030-10-27T03:00, 2030-10-27T02:00:00.000Z",
			"Europe/Berlin, 1890-01-15T08:00, 1890-01-15T07:06:32.000Z",
			"America/New_York, 2030-03-10T02:30, 2030-03-10T07:30:00.000Z",
			"America/New_York, 2030-11-03T01:30, 2030-11-03T05:30:00.000Z",
			"America/Santiago, 2030-09-08T00:30, 2030-09-08T04:30:00.000Z",
			"Australia/Lord_Howe, 2030-10-06T02:15, 2030-10-05T15:45:00.000Z",
			"Australia/Lord_Howe, 2030-04-07T01:45, 2030-04-06T14:45:00.000Z",
			"Asia/Kolkata, 2030-07-15T08:00, 2030-07-15T02:30:00.000Z",
			"Pacific/Apia, 2011-12-30T12:00, 2011-12-30T22:00:00.000Z" })
	void runGivesTheTimeOfTheStandardWhenALocalTimeOccursOnceTwiceOrNever(String timeZone, String local, String utc) {
		assertEquals(List.of(utc, utc, utc), resultOf(timeZone, """
				const [year, month, day, hour, minute] = 'LOCAL'.split(/[-T:]/).map(Number);
				const changed = new Date(year, 0, 5, hour, minute);
				changed.setMonth(month - 1, day);
				return [new Date('LOCAL'), new Date(year, month - 1, day, hour, minute), changed];"""
			.replace("LOCAL", local)));
	}

	/** Each row: a text and its time in UTC, or {@code null} for an invalid date. */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', nullValues = "null", value = { "2030-01-15 | 2030-01-15T00:00:00.000Z",
			"2030-07 | 2030-07-01T00:00:00.000Z", "2030 | 2030-01-01T00:00:00.000Z",
			"2030-01-15T08:00 | 2030-01-15T07:00:00.000Z", "2030-07-15T08:00:15 | 2030-07-15T06:00:15.000Z",
			"2030-01-15T08:00:15.250 | 2030-01-15T07:00:15.250Z", "2030-01-15T24:00 | 2030-01-15T23:00:00.000Z",
			"+002030-01-15T08:00 | 2030-01-15T07:00:00.000Z", "2030-01-15T08:00Z | 2030-01-15T08:00:00.000Z",
			"2030-01-15T08:00+02:00 | 2030-01-15T06:00:00.000Z", "2030-01-15T08:00-05:00 | 2030-01-15T13:00:00.000Z",
			"2030-01-15 08:00 | 2030-01-15T07:00:00.000Z", "2030/07/15 08:00 | 2030-07-15T06:00:00.000Z",
			"01/15/2030 | 2030-01-14T23:00:00.000Z", "Jan 15, 2030 08:00 PM | 2030-01-15T19:00:00.000Z",
			"15 July 2030 08:00 | 2030-07-15T06:00:00.000Z", "Tue Jan 15 2030 | 2030-01-14T23:00:00.000Z",
			"Tue Jan 15 2030 08:00:00 | 2030-01-15T07:00:00.000Z",
			"Tue Jan 15 2030 08:00:00 GMT-0500 (EST) | 2030-01-15T13:00:00.000Z",
			"Tue, 15 Jan 2030 08:00:00 GMT | 2030-01-15T08:00:00.000Z", "Jan 15 2030 08:00 UTC | 2030-01-15T08:00:00.000Z",
			"2030-01-15T25:00 | null", "tomorrow | null" })
	void runReadsATextAsALocalTimeOnlyWhenTheTextHasNoOffsetAndIsNoIsoDate(String text, String utc) {
		assertResult("[ JSON, true ]".replace("JSON", utc == null ? "null" : "\"" + utc + "\""), resultOf(BERLIN, """
				const date = new Date('TEXT');
				return [date, Object.is(Date.parse('TEXT'), date.getTime())];""".replace("TEXT", text)));
	}

	/** Each row: the time zone, a time in UTC, its local text without the name of the time zone, and its text in UTC. */
	@ParameterizedTest(name = "{1} in {0}")
	@CsvSource(delimiter = '|', value = {
			"Europe/Berlin | 2030-01-15T07:00Z | Tue Jan 15 2030 08:00:00 GMT+0100 | Tue, 15 Jan 2030 07:00:00 GMT",
			"Europe/Berlin | 2030-07-14T22:30Z | Mon Jul 15 2030 00:30:00 GMT+0200 | Sun, 14 Jul 2030 22:30:00 GMT",
			"Europe/Berlin | 2030-10-27T00:30Z | Sun Oct 27 2030 02:30:00 GMT+0200 | Sun, 27 Oct 2030 00:30:00 GMT",
			"Europe/Berlin | 2030-10-27T01:30Z | Sun Oct 27 2030 02:30:00 GMT+0100 | Sun, 27 Oct 2030 01:30:00 GMT",
			"Europe/Berlin | 1890-01-15T07:00Z | Wed Jan 15 1890 07:53:28 GMT+0053 | Wed, 15 Jan 1890 07:00:00 GMT",
			"America/New_York | 2030-01-15T02:00Z | Mon Jan 14 2030 21:00:00 GMT-0500 | Tue, 15 Jan 2030 02:00:00 GMT",
			"Asia/Kolkata | 2030-01-15T07:00Z | Tue Jan 15 2030 12:30:00 GMT+0530 | Tue, 15 Jan 2030 07:00:00 GMT",
			"UTC | 2030-01-15T07:00Z | Tue Jan 15 2030 07:00:00 GMT+0000 | Tue, 15 Jan 2030 07:00:00 GMT" })
	void runWritesTheLocalTimeWithItsOffsetWhenTheCodeMakesATextFromADate(String timeZone, String time, String local,
			String utc) {
		assertEquals(List.of(local, local, local, utc, utc), resultOf(timeZone, """
				const date = new Date('TIME');
				const withoutName = text => text.replace(/ \\([^)]*\\)$/, '');
				return [withoutName(date.toString()), withoutName(`${date}`),
				    date.toDateString() + ' ' + withoutName(date.toTimeString()), date.toUTCString(), date.toGMTString()];"""
			.replace("TIME", time)));
	}

	/**
	 * The standard does not give the form of these texts. So the code looks only for the local parts in them: in Kolkata, it
	 * is 05:00:15 on the first day of 2031. The language and the time zone in the call have no effect.
	 */
	@Test
	void runWritesTheLocalTimeWithoutTheLanguageAndTheTimeZoneOfTheCallWhenTheCodeCallsALocaleFunction() {
		assertResult("[ [true, true, true], [true, true, true] ]", resultOf("Asia/Kolkata", """
				const date = new Date('2030-12-31T23:30:15Z');
				const names = ['toLocaleString', 'toLocaleDateString', 'toLocaleTimeString'];
				const hasTheLocalParts = [text => /\\b2031\\b/.test(text) && /\\b0?5:00:15\\b/.test(text),
				    text => /\\b2031\\b/.test(text), text => /\\b0?5:00:15\\b/.test(text)];
				return [names.map((name, index) => hasTheLocalParts[index](date[name]())),
				    names.map(name => date[name]('de-DE', { timeZone: 'America/New_York' }) === date[name]())];"""));
	}

	/** Each row: an expression, and its result as JSON. */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', quoteCharacter = '`', value = {
			"JSON.stringify({ at: new Date(2030, 0, 15, 8) }) | \"{\\\"at\\\":\\\"2030-01-15T07:00:00.000Z\\\"}\"",
			"new Date(new Date(2030, 0, 15, 8, 0, 0, 5)) | \"2030-01-15T07:00:00.005Z\"",
			"new Date(Object.assign(new Date(0), { valueOf: () => 5 })) | \"1970-01-01T00:00:00.000Z\"",
			"new Date({ valueOf: () => 5 }) | \"1970-01-01T00:00:00.005Z\"",
			"new Date({ toString: () => '2030-01-15T08:00' }) | \"2030-01-15T07:00:00.000Z\"",
			"new Date({ [Symbol.toPrimitive]: hint => hint === 'default' ? '2030-01-15T08:00' : 5 }) | "
					+ "\"2030-01-15T07:00:00.000Z\"",
			"new Date(new String('2030-01-15T08:00')) | \"2030-01-15T07:00:00.000Z\"",
			"new Date(null) | \"1970-01-01T00:00:00.000Z\"", "new Date(undefined) | null",
			"new Date(2030, 0, 15, 8) - new Date(2030, 0, 15, 7, 59) | 60000",
			"new Date(2030, 0, 15, 8) + '' === new Date(2030, 0, 15, 8).toString() | true",
			"Date.parse(new Date(2030, 6, 15, 8).toString()) === new Date(2030, 6, 15, 8).getTime() | true",
			"Date.UTC(2030, 0, 15, 8) | 1894694400000",
			"typeof Date(0) + ' ' + (Math.abs(Date.parse(Date(0)) - Date.now()) < 5000) | \"string true\"",
			"Math.abs(new Date() - Date.now()) < 5000 | true",
			"new Function('return new Date(2030, 0, 15, 8)')() | \"2030-01-15T07:00:00.000Z\"",
			"[new Date(0) instanceof Date, Date.prototype.constructor === Date, new Date(0).constructor === Date] | "
					+ "[true, true, true]",
			"[Object.getPrototypeOf(Date) === Function.prototype, Object.getPrototypeOf(new Date(0)) === Date.prototype] | "
					+ "[true, true]",
			"Object.prototype.toString.call(new Date(0)) | \"[object Date]\"",
			"[Date.name, Date.length, Date.UTC.length, Date.parse.length] | [\"Date\", 7, 7, 1]",
			"[Reflect.ownKeys(Date).sort(), Reflect.ownKeys(new Date(0)), Object.keys(Date), Object.keys(Date.prototype)] | "
					+ "[[\"UTC\", \"length\", \"name\", \"now\", \"parse\", \"prototype\"], [], [], []]" })
	void runGivesTheResultOfTheStandardWhenTheCodeUsesADateAsAnObject(String expression, String json) {
		assertResult(json, resultOf(BERLIN, "return " + expression + ";"));
	}

	/** Each function of a date for the local time, and each one that changes a date in UTC, with the number of its parameters. */
	@Test
	void runFindsEachFunctionWithTheNameAndTheParametersOfTheStandardWhenTheCodeListsThem() {
		String functions = "getDate 0, getDay 0, getFullYear 0, getHours 0, getMilliseconds 0, getMinutes 0, getMonth 0, "
				+ "getSeconds 0, getTimezoneOffset 0, getYear 0, setDate 1, setFullYear 3, setHours 4, setMilliseconds 1, "
				+ "setMinutes 3, setMonth 2, setSeconds 2, setUTCDate 1, setUTCFullYear 3, setUTCHours 4, "
				+ "setUTCMilliseconds 1, setUTCMinutes 3, setUTCMonth 2, setUTCSeconds 2, setYear 1, toDateString 0, "
				+ "toLocaleDateString 0, "
				+ "toLocaleString 0, toLocaleTimeString 0, toString 0, toTimeString 0";

		assertEquals(functions, resultOf(BERLIN, """
				return 'FUNCTIONS'.split(', ').map(text => Date.prototype[text.split(' ')[0]])
				    .map(member => member.name + ' ' + member.length).join(', ');""".replace("FUNCTIONS", functions)));
	}

	/** The class of the code adds 1 day to a date. In the night between the 2 days, the summer time starts. */
	@Test
	void runGivesADateOfTheClassWithTheLocalTimeWhenTheCodeHasItsOwnClassOfDates() {
		assertResult("[ \"2030-03-31T06:00:00.000Z\", 8, true, true, \"Day\" ]", resultOf(BERLIN, """
				class Day extends Date {
				  next() { return new Day(this.getFullYear(), this.getMonth(), this.getDate() + 1, this.getHours()); }
				}
				const next = new Day(2030, 2, 30, 8).next();
				return [next, next.getHours(), next instanceof Day, next instanceof Date, next.constructor.name];"""));
	}

	/**
	 * Each row: an expression, and its result as JSON. The first date and the last date of the standard are 8.64e15
	 * milliseconds from 1970. Their local time in Berlin is later, and it can be after the last date in UTC.
	 */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', quoteCharacter = '`', value = {
			"new Date(8.64e15) | \"+275760-09-13T00:00:00.000Z\"", "new Date(8.64e15 + 1) | null",
			"[new Date(8.64e15).getDate(), new Date(8.64e15).getHours()] | [13, 2]",
			"new Date(8.64e15).toString().replace(/ \\([^)]*\\)$/, '') | \"Sat Sep 13 275760 02:00:00 GMT+0200\"",
			"new Date(275760, 8, 13, 2) | \"+275760-09-13T00:00:00.000Z\"", "new Date(275760, 8, 13, 2, 0, 0, 1) | null",
			"Number.isNaN(new Date(8.64e15).setMilliseconds(1)) | true",
			"new Date(8.64e15).setHours(1) | 8639999996400000",
			"[new Date(-8.64e15).getFullYear(), new Date(-8.64e15).getMinutes()] | [-271821, 53]",
			"new Date(-271821, 3, 20, 0, 53, 28) | \"-271821-04-20T00:00:00.000Z\"",
			"new Date(-271821, 3, 20, 0, 53, 27) | null", "new Date('+275760-09-13T02:01') | null",
			"['toString', 'toDateString', 'toTimeString', 'toLocaleString', 'toUTCString']"
					+ ".every(name => new Date(NaN)[name]() === 'Invalid Date') | true",
			"['getHours', 'getDay', 'getYear', 'getTimezoneOffset']"
					+ ".every(name => Number.isNaN(new Date(NaN)[name]())) | true" })
	void runGivesTheResultOfTheStandardWhenADateIsAtItsLimitOrInvalid(String expression, String json) {
		assertResult(json, resultOf(BERLIN, "return " + expression + ";"));
	}

	/** The first call also replaces a function of {@code Date}, and no later call finds it. */
	@Test
	void runUsesOnlyTheTimeZoneOfItsCallWhenAPreparedScriptRunsWithOtherTimeZones() {
		PreparedScript script = prepared("""
				const hour = new Date('2030-01-15T07:00:00Z').getHours();
				Date.prototype.getHours = () => 99;
				return hour;""");

		assertEquals(List.of(8, 2, 12, 8), Stream.of(BERLIN, "America/New_York", "Asia/Tashkent", BERLIN)
			.map(timeZone -> resultOf(ENGINE.run(script, ZoneId.of(timeZone), inputsOf("{}"), () -> false)))
			.toList());
	}

	/**
	 * The code replaces each function of the objects that JavaScript uses for lists, texts, numbers and calls. It also gives
	 * each object a function for a change of the field {@code 0}. The dates still give the local time, so no function of the
	 * code gets a value of the script engine.
	 */
	@Test
	void runGivesTheLocalTimeAndCallsNoFunctionOfTheCodeWhenTheCodeReplacedTheFunctionsOfJavaScript() {
		assertEquals("8 9 2030-07-15T06:00:00.000Z 2030-07-15T06:00:00.000Z Tue Jan 15 2030 true calls: 0",
				resultOf(BERLIN, """
						const owners = [Object, Object.prototype, Function.prototype, Array, Array.prototype, Map.prototype,
						    WeakMap.prototype, Set.prototype, WeakSet.prototype, Number, Number.prototype, String,
						    String.prototype, RegExp.prototype, Math, JSON, Reflect, Symbol.prototype,
						    Object.getPrototypeOf([][Symbol.iterator]())];
						const { defineProperty, getOwnPropertyDescriptor } = Object;
						const { ownKeys } = Reflect;
						let calls = 0;
						for (let owner = 0; owner < owners.length; owner++) {
						  const names = ownKeys(owners[owner]);
						  for (let name = 0; name < names.length; name++) {
						    const { value, configurable } = getOwnPropertyDescriptor(owners[owner], names[name]);
						    if (typeof value === 'function' && configurable && names[name] !== 'constructor') {
						      defineProperty(owners[owner], names[name], { value() { calls++; } });
						    }
						  }
						}
						defineProperty(Object.prototype, '0', { set() { calls++; } });
						new Date(0).setFullYear();
						const winter = new Date('2030-01-15T07:00Z');
						const changed = new Date(2030, 0, 15, 8);
						changed.setMonth(6);
						const text = winter.toString();
						const isLocal = text >= 'Tue Jan 15 2030 08:00:00 GMT+0100'
						    && text < 'Tue Jan 15 2030 08:00:00 GMT+0101';
						return winter.getHours() + ' ' + new Date('2030-07-15T07:00Z').getHours() + ' '
						    + new Date('2030-07-15T08:00').toISOString() + ' ' + changed.toISOString() + ' '
						    + winter.toDateString() + ' ' + isLocal + ' calls: ' + calls;"""));
	}

	/** Each argument: the kind of the error, the code, the name of the error, and its line in the code. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("codesWithAnErrorOfADate")
	void runGivesTheErrorNameAndTheLineOfTheCodeWhenADateGivesAnError(String kind, String code, String name, int line) {
		assertEquals(new ScriptOutcome.Failed(name, line), run(BERLIN, code));
	}

	static Stream<Arguments> codesWithAnErrorOfADate() {
		return Stream.of(
				arguments("the ISO form of an invalid date", "const date = new Date(NaN);\nreturn date.toISOString();",
						"RangeError", 2),
				arguments("a symbol as a date", "const id = Symbol('id');\n\nreturn new Date(id);", "TypeError", 3),
				arguments("a large whole number as an hour", "const hour = 8n;\nreturn new Date(2030, 0, 15, hour);",
						"TypeError", 2),
				arguments("a function of a date on another object",
						"const other = Object.create(new Date(0));\nreturn other.getHours();", "TypeError", 2),
				arguments("an error of the code in a part of a date", """
						const hour = { valueOf() {
						  throw new RangeError('closed');
						} };
						return new Date(2030, 0, 15, hour);""", "RangeError", 2));
	}

	/** 10,000 dates in 400 years, which are not in the order of the time. Each local hour counts with another factor. */
	@Test
	void runGivesTheLocalHourOfEachDateWhenTheDatesAreInManyYears() {
		assertEquals(597784918, resultOf(BERLIN, """
				let sum = 0;
				for (let i = 0; i < 10000; i++) {
				  sum += i * new Date(Date.UTC(1890 + i * 7 % 400, i % 12, 1 + i % 28, i % 24)).getHours();
				}
				return sum;"""));
	}

	/** Compares the result as a JSON value. */
	private static void assertResult(String json, Object result) {
		assertEquals(valueOf(json), result);
	}

	/** @return the result of a code without inputs, as a value of Java */
	private static Object resultOf(String timeZone, String code) {
		return resultOf(run(timeZone, code));
	}

	private static Object resultOf(ScriptOutcome outcome) {
		return valueOf(assertInstanceOf(ScriptOutcome.Returned.class, outcome).json());
	}

	private static ScriptOutcome run(String timeZone, String code) {
		return ENGINE.run(prepared(code), ZoneId.of(timeZone), inputsOf("{}"), () -> false);
	}

	private static PreparedScript prepared(String code) {
		ScriptPreparation preparation = ENGINE.prepare(code, List.of(), LIMITS, new WaitBudget(Duration.ofSeconds(30)));
		return assertInstanceOf(ScriptPreparation.Prepared.class, preparation).script();
	}

}
