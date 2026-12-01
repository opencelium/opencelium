package io.opencelium.core.user;

import java.time.Duration;
import java.time.Instant;

/**
 * The TOTP block of 1 OpenCelium user: the count of its wrong codes and the end of the block. Before core compares a
 * code, the request takes an attempt, which counts as a wrong code until a correct code sets the count to 0. A request
 * gets no attempt during a block, and the request whose count is at the limit starts a block of 15 minutes, in which
 * core refuses each code of the user. Thus core compares at most the limit of codes before a block, also when requests
 * run at the same time. The count is 0 from the start of a block on, so after the 15 minutes the count starts again.
 * The limit comes from the caller, so that a change of the setting applies at the next attempt.
 * <p>
 * The block of a user that never gave a wrong code is {@link #NONE}.
 *
 * @param wrongCodes the number of attempts since the last correct code or the start of the last block
 * @param end        the end of the last block, or {@code null} when no block started
 */
public record TotpBlock(int wrongCodes, Instant end) {

	/** No wrong code and no block: the state of a user that never gave a wrong code. */
	public static final TotpBlock NONE = new TotpBlock(0, null);

	/** The time in which core refuses each code of the user after a block started; a fixed value of the code. */
	private static final Duration DURATION = Duration.ofMinutes(15);

	/** Whether core refuses each code of the user at the instant. */
	public boolean isBlockedAt(Instant at) {
		return end != null && at.isBefore(end);
	}

	/**
	 * The state after a request asks for an attempt at the instant, before core compares its code. The request gets the
	 * attempt when the state that this method gives is not blocked at the instant. During a block the state stays. A
	 * count at the limit gives no attempt and starts a block, with the count 0: the count is at the limit when the
	 * attempts in flight used the limit, when an admin lowered the limit, or when a request stopped after its attempt,
	 * and a count that stays at the limit would refuse each later request without an end. Else the attempt counts 1.
	 *
	 * @param limit the number of wrong codes that starts the block, 1 or more
	 * @param at    the instant of the request
	 */
	public TotpBlock afterAttempt(int limit, Instant at) {
		if (isBlockedAt(at)) {
			return this;
		}
		return wrongCodes >= limit ? startedAt(at) : new TotpBlock(wrongCodes + 1, end);
	}

	/**
	 * The state after the code of an attempt was wrong, from the state that the attempt gave, not from a new read. The
	 * request whose attempt reached the limit starts the block, with the count 0; the state of an attempt below the limit
	 * stays, because its count is already in the state. Thus of wrong codes that run at the same time, only the one with
	 * the last attempt of the limit starts the block.
	 *
	 * @param limit the number of wrong codes that starts the block, 1 or more
	 * @param at    the instant of the wrong code
	 */
	public TotpBlock afterWrongCode(int limit, Instant at) {
		return wrongCodes >= limit ? startedAt(at) : this;
	}

	private static TotpBlock startedAt(Instant at) {
		return new TotpBlock(0, at.plus(DURATION));
	}

}
