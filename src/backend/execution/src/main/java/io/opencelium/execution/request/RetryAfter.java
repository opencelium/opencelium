package io.opencelium.execution.request;

import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.Optional;

import org.springframework.http.HttpHeaders;

/// The text of each kind shows no time: a header is a value of the external system, and a log line can show the text of a
/// record.
public sealed interface RetryAfter {

	/// The limit of the wait before a next try and of the wait of a connector after a refusal. The wait at a pace has no
	/// limit.
	Duration LONGEST_WAIT = Duration.ofHours(1);

	static Optional<RetryAfter> of(String header) {
		return Delay.in(header).or(() -> Date.in(header));
	}

	Duration waitFrom(Instant now);

	record Delay(Duration length) implements RetryAfter {

		private static final long LARGEST_NUMBER = Integer.MAX_VALUE;

		private static Optional<RetryAfter> in(String header) {
			long seconds = 0;
			for (int i = 0; i < header.length(); i++) {
				int digit = header.charAt(i) - '0';
				if (digit < 0 || digit > 9) {
					return Optional.empty();
				}
				// HTTP has no limit for the digits, so a number that is too large for a long is correct too.
				seconds = Math.min(seconds * 10 + digit, LARGEST_NUMBER);
			}
			return header.isEmpty() ? Optional.empty() : Optional.of(new Delay(Duration.ofSeconds(seconds)));
		}

		@Override
		public Duration waitFrom(Instant now) {
			return length;
		}

		@Override
		public String toString() {
			return "Delay[]";
		}

	}

	record Date(Instant end) implements RetryAfter {

		private static final int MOST_CHARACTERS = "Wednesday, 02-Jan-30 02:00:10 GMT".length();

		/// The parser of Spring refuses this form when the day has 1 digit, because 2 spaces are then before the day.
		private static final DateTimeFormatter WITHOUT_TIME_ZONE = DateTimeFormatter
			.ofPattern("EEE MMM ppd HH:mm:ss yyyy", Locale.US)
			.withZone(ZoneOffset.UTC);

		private static Optional<RetryAfter> in(String header) {
			if (header.length() > MOST_CHARACTERS) {
				return Optional.empty();
			}
			return withTimeZone(header).or(() -> withoutTimeZone(header)).map(Date::new);
		}

		private static Optional<Instant> withTimeZone(String header) {
			HttpHeaders headers = new HttpHeaders();
			headers.set(HttpHeaders.RETRY_AFTER, header);
			try {
				return Optional.ofNullable(headers.getFirstZonedDateTime(HttpHeaders.RETRY_AFTER)).map(Instant::from);
			}
			catch (IllegalArgumentException incorrect) {
				return Optional.empty();
			}
		}

		private static Optional<Instant> withoutTimeZone(String header) {
			try {
				return Optional.of(WITHOUT_TIME_ZONE.parse(header, Instant::from));
			}
			catch (DateTimeException incorrect) {
				return Optional.empty();
			}
		}

		@Override
		public Duration waitFrom(Instant now) {
			return end.isAfter(now) ? Duration.between(now, end) : Duration.ZERO;
		}

		@Override
		public String toString() {
			return "Date[]";
		}

	}

}
