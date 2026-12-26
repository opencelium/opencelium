package io.opencelium.execution.script.quickjs;

import java.time.Instant;
import java.time.ZoneId;
import java.time.zone.ZoneOffsetTransition;
import java.time.zone.ZoneRules;

/**
 * Tells the sandbox the offset of a time zone, because QuickJS knows only UTC. An answer is for the full period with the
 * same offset, for example a summer, so our own code in the sandbox asks only 1 time for all dates of a period.
 * <p>
 * The code of a script has no way to this question. But the answer would be harmless for it too: it has only 3 numbers of
 * the public time zone data, an incorrect question gives no exception, and many questions fill no memory of the process,
 * because Java keeps only the changes of some years for each time zone.
 */
final class OffsetPeriod {

	private static final long MILLIS_OF_A_DAY = 24L * 60 * 60 * 1000;

	/**
	 * The first and the last time of a question have this distance from 1970. The last date of JavaScript is 100,000,000 days
	 * after 1970. Its local time can be almost 1 day later, and the look for a local time starts 1 day before it.
	 */
	private static final long LAST_TIME = 100_000_002L * MILLIS_OF_A_DAY;

	private static final String INCORRECT_QUESTION = "";

	private OffsetPeriod() {
	}

	/**
	 * @param time     a time as the sandbox writes it: a whole number of milliseconds from 1970 in UTC
	 * @param timeZone the time zone of the script
	 * @return a JSON object with the {@code offset} of the period around the time, its {@code start} and its {@code end},
	 *         in milliseconds. The end is the first time after the period. An empty text for a text that is no such number,
	 *         and for a time that no date can need.
	 */
	static String at(String time, ZoneId timeZone) {
		long millis;
		try {
			millis = Long.parseLong(time);
		}
		catch (NumberFormatException _) {
			return INCORRECT_QUESTION;
		}
		return millis < -LAST_TIME || millis > LAST_TIME ? INCORRECT_QUESTION : at(millis, timeZone.getRules());
	}

	private static String at(long millis, ZoneRules rules) {
		Instant time = Instant.ofEpochMilli(millis);
		// The period starts at this time when the offset changes at it, so the look back starts after it.
		ZoneOffsetTransition start = rules.previousTransition(time.plusMillis(1));
		ZoneOffsetTransition end = rules.nextTransition(time);
		return "{\"offset\":" + rules.getOffset(time).getTotalSeconds() * 1000L
				+ ",\"start\":" + (start == null ? -LAST_TIME : millisOf(start))
				+ ",\"end\":" + (end == null ? LAST_TIME + 1 : millisOf(end)) + "}";
	}

	private static long millisOf(ZoneOffsetTransition change) {
		return change.toEpochSecond() * 1000;
	}

}
