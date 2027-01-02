package io.opencelium.core.settings;

import java.util.List;

import io.opencelium.common.text.TerminalText;
import io.opencelium.core.tenant.json.StoredJson;
import io.opencelium.execution.request.ProxyAddress;
import io.opencelium.execution.secrets.TlsContext;

public enum SettingType {

	TEXT,

	INTEGER,

	HOST,

	/** Not the mask: a client that sends a read back must not replace the secret with it. */
	SECRET,

	BOOLEAN,

	CERTIFICATE,

	LIST;

	public boolean validate(Object value, int min, int max) {
		return switch (this) {
			case TEXT -> isText(value, min, max);
			case SECRET -> isText(value, min, max) && !SettingsService.MASK.equals(value);
			case INTEGER -> isWholeNumber(value) && inside(((Number) value).longValue(), min, max);
			case HOST -> value instanceof String host && inside(host.length(), min, max) && ProxyAddress.isHost(host);
			case BOOLEAN -> value instanceof Boolean;
			case CERTIFICATE -> value instanceof String pem && inside(pem.length(), min, max)
					&& !TlsContext.certificatesOf(pem).isEmpty();
			case LIST -> value instanceof List<?> items && inside(items.size(), min, max);
		};
	}

	/**
	 * A line feed or a bidi control could forge a line of a log or of a terminal that shows the value. A text that the
	 * database changes would never again be equal to the value that a change expects.
	 */
	private static boolean isText(Object value, int min, int max) {
		return value instanceof String text && inside(text.length(), min, max)
				&& TerminalText.firstControl(text).isEmpty() && StoredJson.keepsText(text);
	}

	private static boolean inside(long value, int min, int max) {
		return value >= min && value <= max;
	}

	private static boolean isWholeNumber(Object value) {
		return value instanceof Integer || value instanceof Long || value instanceof Short || value instanceof Byte;
	}

}
