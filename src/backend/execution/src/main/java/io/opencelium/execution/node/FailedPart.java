package io.opencelium.execution.node;

import org.jspecify.annotations.Nullable;

/// 1 failed request. `request` and `element` count from 0, and only a node with `split` gives them a meaning.
///
/// @param element `null` for a failure that no single element caused
/// @param step    `null` for a failure of the request itself, and not of an authentication step
public record FailedPart(String path, int request, @Nullable Integer element, @Nullable String step,
		@Nullable Integer statusCode, NodeErrorCode code, String message) {

	/// Without the message: it can name a value of a filter, and a log line can show the text of a record.
	@Override
	public String toString() {
		return "FailedPart[path=" + path + ", request=" + request + ", element=" + element + ", step=" + step
				+ ", statusCode=" + statusCode + ", code=" + code + "]";
	}

}
