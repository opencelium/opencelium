package io.opencelium.execution.ocel;

import java.util.Locale;

/** An HTTP client can compare the text of a constant in the error of a node, so a constant must keep its name. */
public enum MissingReason {

	NOT_EXECUTED,

	NO_ROUND,

	NO_PART,

	NO_VARIABLE,

	NO_ITEM,

	NOT_READABLE,

	NO_PLACE;

	public String text() {
		return name().toLowerCase(Locale.ROOT).replace('_', '-');
	}

}
