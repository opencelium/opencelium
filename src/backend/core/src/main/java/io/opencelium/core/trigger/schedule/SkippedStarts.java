package io.opencelium.core.trigger.schedule;

import java.time.Instant;

import org.jspecify.annotations.Nullable;

/// `lastAt` and `code` are of the last skipped start, and null before the first one. A stored schedule holds this value,
/// so another name of a component loses the stored one.
record SkippedStarts(long count, @Nullable Instant lastAt, @Nullable String code) {

	static final SkippedStarts NONE = new SkippedStarts(0, null, null);

}
