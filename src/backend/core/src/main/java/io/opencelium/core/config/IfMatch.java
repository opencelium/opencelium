package io.opencelium.core.config;

public sealed interface IfMatch {

	static IfMatch of(String header) {
		if (header == null || header.equals("*")) {
			return new Missing();
		}
		boolean quoted = header.length() > 2 && header.startsWith("\"") && header.endsWith("\"");
		String text = quoted ? header.substring(1, header.length() - 1) : "";
		return isWrittenRevision(text) ? revision(text) : new NoRevision();
	}

	/** {@code Long.parseLong} also reads a sign, a 0 at the start and the digits of other scripts. */
	private static boolean isWrittenRevision(String text) {
		return !text.isEmpty() && text.charAt(0) != '0' && text.chars().allMatch(digit -> digit >= '0' && digit <= '9');
	}

	private static IfMatch revision(String text) {
		try {
			return new Revision(Long.parseLong(text));
		}
		catch (NumberFormatException tooLarge) {
			return new NoRevision();
		}
	}

	record Missing() implements IfMatch {

	}

	record Revision(long number) implements IfMatch {

	}

	record NoRevision() implements IfMatch {

	}

}
