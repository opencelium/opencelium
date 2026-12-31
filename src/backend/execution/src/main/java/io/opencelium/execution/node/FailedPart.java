package io.opencelium.execution.node;

import org.jspecify.annotations.Nullable;

/// 1 failed request of a node with `split`. `request` and `element` count from 0.
///
/// @param element `null` for a failure that no single element caused
/// @param step    `null` for a failure of the request itself, and not of an authentication step
public record FailedPart(String path, int request, @Nullable Integer element, @Nullable String step,
		@Nullable Integer statusCode, NodeErrorCode code, String message) {

}
