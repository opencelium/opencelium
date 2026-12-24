package io.opencelium.core.workflow.shared;

import java.time.ZoneId;

/**
 * The form of a time zone: a name of the IANA time zone database that the installed Java knows, for example
 * {@code Europe/Berlin} or {@code UTC}. An offset, for example {@code +02:00}, is no zone name, because it does not know
 * the summer time. A name that starts with {@code SystemV/} is no zone name either: Java has it, and the database does
 * not.
 */
public final class ZoneName {

	/** The start of the old names that Java adds to the names of the database. */
	private static final String ONLY_IN_JAVA = "SystemV/";

	private ZoneName() {
	}

	/**
	 * Reads the names of the installed Java at each call, so an update of its time zone data brings the new names.
	 *
	 * @param text a text, also an empty one
	 * @return {@code true} when the text is a zone name; capital letters and small letters are different
	 */
	public static boolean isZoneName(String text) {
		return ZoneId.getAvailableZoneIds().contains(text) && !text.startsWith(ONLY_IN_JAVA);
	}

}
