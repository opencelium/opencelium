package io.opencelium.execution.state;

import java.util.List;

/// The end of the last round of `rounds` deletes the value. The caller must give encrypted bytes.
public record SavedValue(List<Round> rounds, byte[] value) {

	public SavedValue {
		rounds = List.copyOf(rounds);
	}

}
