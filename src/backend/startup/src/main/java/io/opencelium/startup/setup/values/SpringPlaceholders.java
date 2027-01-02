package io.opencelium.startup.setup.values;

public final class SpringPlaceholders {

	private SpringPlaceholders() {
	}

	/// Spring resolves each placeholder, also one in the value of a variable. A backslash keeps a `${` as text, but only
	/// when a `}` closes it, with each `{` counted: before another `${`, Spring keeps the backslash in the value.
	public static String escaped(String text) {
		var escaped = new StringBuilder(text);
		int unmatched = 0;
		// From the end, so that an insert does not move a character that comes next.
		for (int i = text.length() - 1; i >= 0; i--) {
			char c = text.charAt(i);
			if (c == '}') {
				unmatched++;
			}
			else if (c == '{' && unmatched > 0) {
				unmatched--;
				if (i > 0 && text.charAt(i - 1) == '$') {
					escaped.insert(i - 1, '\\');
				}
			}
		}
		return escaped.toString();
	}

}
