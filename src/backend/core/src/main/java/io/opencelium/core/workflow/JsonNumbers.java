package io.opencelium.core.workflow;

import java.util.regex.Pattern;

public final class JsonNumbers {

	/// The number classes of Java also read texts that are no JSON, for example `+5`, `05` and digits that are not ASCII.
	private static final Pattern FORM = Pattern.compile("-?(?:0|[1-9][0-9]*)(?:\\.[0-9]+)?(?:[eE][+-]?[0-9]+)?");

	private JsonNumbers() {
	}

	public static boolean isNumber(String text) {
		return FORM.matcher(text).matches();
	}

}
