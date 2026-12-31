package io.opencelium.execution.request;

import org.jspecify.annotations.Nullable;

/// The refusal of a request by an external system that gets too many of them. `retryAfter` is `null` also when the header
/// is incorrect.
public record TooManyRequests(@Nullable RetryAfter retryAfter) {

}
