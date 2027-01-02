package io.opencelium.startup.setup.files;

import java.util.SequencedMap;

import io.opencelium.startup.setup.values.SetupNames;

public final class EnvRenderer {

	private static final String NEEDS_QUOTES = "\"'\\#$`;&|<>()*?[]{}~!";

	private static final String ESCAPED = "\\\"$`";

	private EnvRenderer() {
	}

	public static String render(SetupNames names, SequencedMap<String, String> values) {
		var text = new StringBuilder("# Written by ").append(names.product())
				.append(" setup. One KEY=value for each line; application.yml refers to these names.\n");
		values.forEach((key, value) -> text.append(key).append('=').append(quoted(value)).append('\n'));
		return text.toString();
	}

	/**
	 * POSIX sh, {@code EnvironmentFile} of systemd and the start of the application must all read the same value from
	 * this form.
	 */
	private static String quoted(String value) {
		boolean plain = value.chars().noneMatch(c -> Character.isWhitespace(c) || NEEDS_QUOTES.indexOf(c) >= 0);
		if (plain) {
			return value;
		}
		var text = new StringBuilder().append('"');
		value.chars().forEach(c -> {
			if (ESCAPED.indexOf(c) >= 0) {
				text.append('\\');
			}
			text.append((char) c);
		});
		return text.append('"').toString();
	}

}
