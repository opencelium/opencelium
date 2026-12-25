package io.opencelium.common.transport;

import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The start of the bytes of a job message: the format number and then the run ID, in readable form. The bytes of each
 * format have this start, whatever comes after it, so the engine can name the run of a job message that it cannot open.
 * <p>
 * The start is 1 line in ASCII: the format number, a space, the run ID, and a line feed. The line feed ends the run ID,
 * because the bytes after it can look like more characters of the run ID. A start has only 1 correct form.
 *
 * @param format the format number, which names the form of the data and of the bytes after the start; 1 to 999,999,999
 * @param run    the run ID, only lower-case letters and digits, 64 or less
 */
public record JobMessageStart(int format, String run) {

	private static final Pattern FORM = Pattern.compile("([1-9][0-9]{0,8}) ([a-z0-9]{1,64})\n");

	/** The length of the longest start: 9 digits, the space, 64 characters and the line feed. */
	private static final int MAX_LENGTH = 9 + 1 + 64 + 1;

	/** @throws IllegalArgumentException when the format number or the run ID does not have its form */
	public JobMessageStart {
		Objects.requireNonNull(run, "run");
		if (!FORM.matcher(textOf(format, run)).matches()) {
			throw new IllegalArgumentException("A job message starts with a format number of 1 or more and with a run ID"
					+ " of lower-case letters and digits.");
		}
	}

	/** @return the bytes of the start, which are the first bytes of the job message */
	public byte[] toBytes() {
		return textOf(format, run).getBytes(StandardCharsets.US_ASCII);
	}

	/**
	 * Reads the start only, also of a format that this version does not know. The result is not proven: only the signature
	 * shows that core made it.
	 *
	 * @param jobMessage the bytes of a job message, which can be damaged
	 * @return the start; nothing when the bytes do not start with a format number and a complete run ID
	 */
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
