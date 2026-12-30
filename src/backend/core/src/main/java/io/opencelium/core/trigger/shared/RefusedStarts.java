package io.opencelium.core.trigger.shared;

import java.time.Instant;

import org.jspecify.annotations.Nullable;

/// `lastAt` and `code` are of the last start that core refused, and null before the first one. A stored schedule and a
/// stored webhook hold this value, so another name of a component loses the stored one.
public record RefusedStarts(long count, @Nullable Instant lastAt, @Nullable String code) {

	public static final RefusedStarts NONE = new RefusedStarts(0, null, null);

}
