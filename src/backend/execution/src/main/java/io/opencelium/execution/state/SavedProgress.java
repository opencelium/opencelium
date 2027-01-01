package io.opencelium.execution.state;

import org.jspecify.annotations.Nullable;

/// What the file has of a node that did not end, so that it continues: its calculated values, the requests of its
/// divided list and the tries of its open request. `calculated` and `errors` are encrypted.
///
/// @param requests `null` for a node without a divided list
public record SavedProgress(byte @Nullable [] calculated, @Nullable Integer requests, int done, int failed,
		boolean loginFailed, byte @Nullable [] errors, SavedTries tries) {

	/// Without the bytes: a log line can show the text of a record.
	@Override
	public String toString() {
		return "SavedProgress[requests=" + requests + ", done=" + done + ", failed=" + failed + ", tries=" + tries + "]";
	}

}
