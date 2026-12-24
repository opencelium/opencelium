package io.opencelium.core.workflow.shared;

/**
 * The form of a time zone: a name of the IANA time zone database that the installed Java knows, for example
 * {@code Europe/Berlin} or {@code UTC}. An offset, for example {@code +02:00}, is no zone name, because it does not know
 * the summer time. A name that starts with {@code SystemV/} is no zone name either: Java has it, and the database does
 * not.
 */
public final class ZoneName {

	private ZoneName() {
	}

	/**
	 * @param text a text, also an empty one
	 * @return {@code true} when the text is a zone name; capital letters and small letters are different
	 */
	public static boolean isZoneName(String text) {
		throw new UnsupportedOperationException();
	}

}
