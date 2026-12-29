package io.opencelium.execution.script.quickjs;

import java.time.Instant;
import java.time.ZoneId;
import java.time.zone.ZoneOffsetTransition;
import java.time.zone.ZoneRules;

final class OffsetPeriod {

	private static final long MILLIS_OF_A_DAY = 24L * 60 * 60 * 1000;

	/** 100,000,000 days is the last date of JavaScript. Its local time and the look for it need 1 day more each. */
	private static final long LAST_TIME = 100_000_002L * MILLIS_OF_A_DAY;

	private static final String INCORRECT_QUESTION = "";

	private OffsetPeriod() {
	}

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
		// An offset that changes at exactly this time starts the period, so the look back starts after it.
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
