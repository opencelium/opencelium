package io.opencelium.core.settings;

import java.util.List;

import io.opencelium.core.config.TerminalText;
import io.opencelium.execution.request.ProxyAddress;

public enum SettingType {

	TEXT,

	INTEGER,

	HOST,

	/** Not the mask: a client that sends a read back must not replace the secret with it. */
	SECRET,

	BOOLEAN,

	LIST;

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

	/** A line feed or a bidi control could forge a line of a log or of a terminal that shows the value. */
	private static boolean isText(Object value, int min, int max) {
		return value instanceof String text && inside(text.length(), min, max)
				&& TerminalText.firstControl(text).isEmpty();
	}

	private static boolean inside(long value, int min, int max) {
		return value >= min && value <= max;
	}

	private static boolean isWholeNumber(Object value) {
		return value instanceof Integer || value instanceof Long || value instanceof Short || value instanceof Byte;
	}

}
