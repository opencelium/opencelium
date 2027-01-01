package io.opencelium.execution.state;

import java.time.Instant;

import org.jspecify.annotations.Nullable;

import io.opencelium.common.transport.NodeEndReport;

/// The end of 1 step. `accepted` tells that the errors of a failed node did not stop the run. `errors` are encrypted.
public record SavedEnd(NodeEndReport report, Instant at, boolean accepted, byte @Nullable [] errors) {

	/// Without the errors: a log line can show the text of a record.
	@Override
	public String toString() {
		return "SavedEnd[report=" + report + ", at=" + at + ", accepted=" + accepted + "]";
	}

}
