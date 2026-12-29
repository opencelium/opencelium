package io.opencelium.core.user;

import java.time.Duration;
import java.time.Instant;

public record TotpBlock(int wrongCodes, Instant end) {

	public static final TotpBlock NONE = new TotpBlock(0, null);

	private static final Duration DURATION = Duration.ofMinutes(15);

	public boolean isBlockedAt(Instant at) {
		return end != null && at.isBefore(end);
	}

	/**
	 * At the limit or above it, it starts a block and does not only refuse: after a request that stopped between its
	 * attempt and its result, or after an admin lowered the limit, the count stays there, and each later code would be
	 * refused without an end.
	 */
	public TotpBlock afterAttempt(int limit, Instant at) {
		if (isBlockedAt(at)) {
			return this;
		}
		return wrongCodes >= limit ? startedAt(at) : new TotpBlock(wrongCodes + 1, end);
	}

	public TotpBlock afterWrongCode(int limit, Instant at) {
		return wrongCodes >= limit ? startedAt(at) : this;
	}

	private static TotpBlock startedAt(Instant at) {
		return new TotpBlock(0, at.plus(DURATION));
	}

}
