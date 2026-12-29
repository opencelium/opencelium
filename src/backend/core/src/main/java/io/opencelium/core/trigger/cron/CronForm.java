package io.opencelium.core.trigger.cron;

import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;
import org.springframework.scheduling.support.CronExpression;

/// Narrower than the parser of Spring, which accepts some texts and then gives wrong times: `L-28` gives the same time
/// again and again, `28W` to `31W` lose some months, `31W` can also give June 30, `5/2147483647` gives the minutes 0 to
/// 5, and `JANFEB` is December.
record CronForm(CronExpression expression, boolean eachHour, @Nullable CronExpression mondayThe3rd) {

	/// The parser examines each item of a list with `L`, `W` or `#` at each step of its search: 500 characters cost some
	/// milliseconds for 1 time, and 64 KB cost almost 1 second.
	static final int MAX_LENGTH = 500;

	private static final int HOUR = 2;

	private static final int DAY_OF_MONTH = 3;

	private static final int DAY_OF_WEEK = 5;

	private static final String EACH = "*";

	private static final String NUMBER = "\\d{1,2}";

	private static final String MONTH = "(?:" + NUMBER + "|JAN|FEB|MAR|APR|MAY|JUN|JUL|AUG|SEP|OCT|NOV|DEC)";

	private static final String DAY = "(?:" + NUMBER + "|MON|TUE|WED|THU|FRI|SAT|SUN)";

	/// `L-27` is the first day of the shortest month.
	private static final String LAST_DAYS = "L(?:W|-(?:[1-9]|1\\d|2[0-7]))?";

	private static final String NEAREST_WEEKDAY = "(?:0?[1-9]|1\\d|2[0-7])W";

	private static final Set<String> FIRST_WEEKDAY = Set.of("1W", "01W");

	private static final Pattern RULE = Pattern.compile(
			" *" + listOf(part(NUMBER)) + " +" + listOf(part(NUMBER)) + " +" + listOf(part(NUMBER)) + " +"
					+ dayField(part(NUMBER) + "|" + LAST_DAYS + "|" + NEAREST_WEEKDAY) + " +" + listOf(part(MONTH)) + " +"
					+ dayField(part(DAY) + "|" + DAY + "L|" + DAY + "#[1-5]") + " *",
			Pattern.CASE_INSENSITIVE);

	static Optional<CronForm> read(String text) {
		if (text.length() > MAX_LENGTH || !RULE.matcher(text).matches()) {
			return Optional.empty();
		}
		String[] fields = text.toUpperCase(Locale.ROOT).trim().split(" +");
		try {
			return Optional.of(new CronForm(expressionOf(fields), EACH.equals(fields[HOUR]), mondayThe3rdOf(fields)));
		}
		catch (IllegalArgumentException valueOutsideItsField) {
			return Optional.empty();
		}
	}

	/// When the search of the parser comes to Sunday the 2nd, it does not find Monday the 3rd for `1W`. Null for a rule
	/// without `1W`.
	private static @Nullable CronExpression mondayThe3rdOf(String[] fields) {
		if (Stream.of(fields[DAY_OF_MONTH].split(",")).noneMatch(FIRST_WEEKDAY::contains)) {
			return null;
		}
		String[] monday = fields.clone();
		monday[DAY_OF_MONTH] = "3";
		monday[DAY_OF_WEEK] = "MON";
		return expressionOf(monday);
	}

	private static CronExpression expressionOf(String[] fields) {
		return CronExpression.parse(String.join(" ", fields));
	}

	private static String part(String value) {
		return "(?:\\*|" + value + "(?:-" + value + ")?)(?:/" + NUMBER + ")?";
	}

	/// Possessive, because the other quantifiers call themselves for each item: 245 items overflow a stack of 512 KB. The
	/// lookahead makes each item complete, because a possessive list does not try a shorter one.
	private static String listOf(String item) {
		return "(?:" + item + ")(?:,(?:" + item + ")(?![^, ]))*+";
	}

	private static String dayField(String item) {
		return "(?:\\?|" + listOf(item) + ")";
	}

}
