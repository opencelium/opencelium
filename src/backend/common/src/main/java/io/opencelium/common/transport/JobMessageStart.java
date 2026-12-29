package io.opencelium.common.transport;

import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Each later format must have this start too, so that an engine can name the run of a job message that it cannot open.
 */
public record JobMessageStart(int format, String run) {

	/** The line feed ends the run ID, because the bytes after it can look like more characters of the run ID. */
	private static final Pattern FORM = Pattern.compile("([1-9][0-9]{0,8}) ([a-z0-9]{1,64})\n");

	private static final int MAX_LENGTH = 9 + 1 + 64 + 1;

	public JobMessageStart {
		Objects.requireNonNull(run, "run");
		if (!FORM.matcher(textOf(format, run)).matches()) {
			throw new IllegalArgumentException("A job message starts with a format number of 1 or more and with a run ID"
					+ " of lower-case letters and digits.");
		}
	}

	public byte[] toBytes() {
		return textOf(format, run).getBytes(StandardCharsets.US_ASCII);
	}

	/** Proves nothing: without the signature, the run ID can be the one of another run, also of another tenant. */
	public static Optional<JobMessageStart> readFrom(byte[] jobMessage) {
		// This character set gives 1 character for each byte, so bytes that are no text do no harm.
		Matcher start = FORM.matcher(new String(jobMessage, 0, Math.min(jobMessage.length, MAX_LENGTH),
				StandardCharsets.ISO_8859_1));
		return start.lookingAt() ? Optional.of(new JobMessageStart(Integer.parseInt(start.group(1)), start.group(2)))
				: Optional.empty();
	}

	private static String textOf(int format, String run) {
		return format + " " + run + "\n";
	}

}
