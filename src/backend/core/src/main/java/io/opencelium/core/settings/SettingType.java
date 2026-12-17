package io.opencelium.core.settings;

import java.util.List;

import io.opencelium.core.config.TerminalText;
import io.opencelium.execution.request.ProxyAddress;

/**
 * The type of a runtime setting: it gives the JSON form of the value in the settings API, and the rule for a valid
 * value with the bounds of the setting definition. A value of another JSON type is not valid, for example the JSON
 * string {@code "5672"} for an integer.
 */
public enum SettingType {

	/**
	 * A JSON string with a number of characters inside the bounds and without a control character: the rule of
	 * {@link TerminalText}, which the start of core and the setup wizard share. A later feature sends such a value to
	 * another system or shows it in a log line, where a line feed, a NUL or a bidi control can forge a line or change
	 * the meaning of the text.
	 */
	TEXT,

	/** A JSON number without a fraction, inside the bounds. */
	INTEGER,

	/**
	 * A JSON string with a host name or an IP address, with a number of characters inside the bounds. The rule of the
	 * form is {@link ProxyAddress#isHost(String)}, so that a setting, a proxy URL and a no-proxy host accept the same
	 * hosts. It examines the form of the text only and does no DNS lookup:
	 * <ul>
	 * <li>A host name has labels of 1 to 63 letters, digits and hyphens, and a label does not start or end with a
	 * hyphen.</li>
	 * <li>A text whose last label is all digits is an IPv4 address of 4 numbers from 0 to 255.</li>
	 * <li>An IPv6 address has no brackets and no zone.</li>
	 * <li>The text has 253 characters or less, also when the upper bound is larger.</li>
	 * </ul>
	 */
	HOST,

	/**
	 * A JSON string with the rule of {@link #TEXT}, but not the mask {@value SettingsService#MASK}: a read shows the
	 * mask, so a client that sends a read back must not replace the secret with it. The secret storage keeps the value.
	 */
	SECRET,

	/** A JSON boolean, {@code true} or {@code false}. */
	BOOLEAN,

	/**
	 * A JSON array with a number of items inside the bounds. The type examines only the array and its size; the list of
	 * the setting definition examines the items ({@link SettingList}).
	 */
	LIST;

	/**
	 * The rule of the type for 1 value. The settings service applies it to each value of a change. The form of a host
	 * is the rule of {@link ProxyAddress#isHost(String)}, which a feature that examines a host in a text of its own,
	 * for example in a URL, uses too.
	 *
	 * @param value a value from the settings API, never {@code null}
	 * @param min   the lower bound of the setting definition
	 * @param max   the upper bound of the setting definition
	 * @return {@code true} when the value has the JSON form of this type and is inside the bounds
	 */
	public boolean validate(Object value, int min, int max) {
		return switch (this) {
			case TEXT -> isText(value, min, max);
			case SECRET -> isText(value, min, max) && !SettingsService.MASK.equals(value);
			case INTEGER -> isWholeNumber(value) && inside(((Number) value).longValue(), min, max);
			case HOST -> value instanceof String host && inside(host.length(), min, max) && ProxyAddress.isHost(host);
			case BOOLEAN -> value instanceof Boolean;
			case LIST -> value instanceof List<?> items && inside(items.size(), min, max);
		};
	}

	private static boolean isText(Object value, int min, int max) {
		return value instanceof String text && inside(text.length(), min, max)
				&& TerminalText.firstControl(text).isEmpty();
	}

	private static boolean inside(long value, int min, int max) {
		return value >= min && value <= max;
	}

	/** A JSON number without a fraction: the JSON parser gives an integer type for it, and a decimal type else. */
	private static boolean isWholeNumber(Object value) {
		return value instanceof Integer || value instanceof Long || value instanceof Short || value instanceof Byte;
	}

}
