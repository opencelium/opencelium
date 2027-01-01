package io.opencelium.execution.state;

import java.time.Duration;
import java.time.Instant;

import org.jspecify.annotations.Nullable;

/// The tries of the open request of 1 step. `error` is the encrypted failure of the last one, and `statusCode` is the
/// last status code of the node.
public record SavedTries(int failed, int repeats, @Nullable Instant waitEnd, @Nullable Duration waitLength,
		byte @Nullable [] error, @Nullable Integer statusCode) {

	/// Without the error: a log line can show the text of a record.
	@Override
	public String toString() {
		return "SavedTries[failed=" + failed + ", repeats=" + repeats + ", waitEnd=" + waitEnd + ", statusCode="
				+ statusCode + "]";
	}

}
