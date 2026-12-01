package io.opencelium.core.user;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The TOTP block stops the login of 1 OpenCelium user after too many wrong codes. Before core compares a code, the
 * request takes an attempt, which counts as a wrong code: the attempt gets the next count, and the request gets no
 * attempt when the user is blocked or the count is at the limit. A request without an attempt at the limit starts the
 * block, so that a count at the limit does not refuse each later code without an end. After a wrong code, only the
 * request whose attempt reached the limit starts the block, so that of parallel wrong codes 1 gets the response of the
 * block. Core refuses each code of the user for 15 minutes, and the count is 0 from the start of the block, so after
 * the 15 minutes the count starts again. The limit of the installation setting is 1 to 10, with the default 5, and the
 * caller gives it at each step.
 * <p>
 * The attempt is granted when the state after it is not blocked at the instant of the request.
 */
class TotpBlockTest {

	private static final Instant NOW = Instant.parse("2026-11-20T10:00:10Z");

	private static final Duration FIFTEEN_MINUTES = Duration.ofMinutes(15);

	private static final int DEFAULT_LIMIT = 5;

	/** No wrong code and no block: the state of a user that never gave a wrong code. */
	private static final TotpBlock NO_WRONG_CODE = new TotpBlock(0, null);

	@Test
	void afterAttemptGrantsTheAttemptWithTheCountOneWhenNoWrongCodeCame() {
		TotpBlock attempt = NO_WRONG_CODE.afterAttempt(DEFAULT_LIMIT, NOW);

		assertThat(attempt.isBlockedAt(NOW)).as("refused").isFalse();
		assertThat(attempt.wrongCodes()).as("the count").isEqualTo(1);
	}

	@Test
	void afterAttemptGrantsTheAttemptWithTheCountAtTheLimitWhenTheCountIsOneBelowTheLimit() {
		TotpBlock attempt = new TotpBlock(DEFAULT_LIMIT - 1, null).afterAttempt(DEFAULT_LIMIT, NOW);

		assertThat(attempt.isBlockedAt(NOW)).as("refused").isFalse();
		assertThat(attempt.wrongCodes()).as("the count").isEqualTo(DEFAULT_LIMIT);
	}

	@Test
	void afterAttemptRefusesTheAttemptAndStartsTheBlockWithTheCountZeroWhenTheCountIsAtTheLimit() {
		TotpBlock attempt = new TotpBlock(DEFAULT_LIMIT, null).afterAttempt(DEFAULT_LIMIT, NOW);

		assertThat(attempt.isBlockedAt(NOW)).as("refused").isTrue();
		assertThat(attempt.wrongCodes()).as("the count").isZero();
	}

	@Test
	void afterAttemptStartsABlockThatHoldsOneSecondBeforeTheEndOfTheFifteenMinutesWhenTheCountIsAtTheLimit() {
		TotpBlock block = new TotpBlock(DEFAULT_LIMIT, null).afterAttempt(DEFAULT_LIMIT, NOW);

		assertThat(block.isBlockedAt(NOW.plus(FIFTEEN_MINUTES).minusSeconds(1))).isTrue();
	}

	@Test
	void afterAttemptStartsABlockThatEndsOneSecondAfterTheFifteenMinutesWhenTheCountIsAtTheLimit() {
		TotpBlock block = new TotpBlock(DEFAULT_LIMIT, null).afterAttempt(DEFAULT_LIMIT, NOW);

		assertThat(block.isBlockedAt(NOW.plus(FIFTEEN_MINUTES).plusSeconds(1))).isFalse();
	}

	@Test
	void afterAttemptRefusesTheAttemptAndStartsTheBlockWhenTheCountIsAboveALoweredLimit() {
		TotpBlock attempt = new TotpBlock(3, null).afterAttempt(2, NOW);

		assertThat(attempt.isBlockedAt(NOW)).as("refused").isTrue();
		assertThat(attempt.wrongCodes()).as("the count").isZero();
		assertThat(attempt.isBlockedAt(NOW.plus(FIFTEEN_MINUTES).minusSeconds(1)))
			.as("blocked 1 second before the end of the 15 minutes").isTrue();
		assertThat(attempt.isBlockedAt(NOW.plus(FIFTEEN_MINUTES).plusSeconds(1)))
			.as("blocked 1 second after the 15 minutes").isFalse();
	}

	@Test
	void afterAttemptRefusesTheAttemptAndKeepsTheStateWhenTheBlockHolds() {
		TotpBlock block = new TotpBlock(0, NOW.plus(FIFTEEN_MINUTES));
		Instant duringTheBlock = NOW.plus(Duration.ofMinutes(10));

		TotpBlock attempt = block.afterAttempt(DEFAULT_LIMIT, duringTheBlock);

		assertThat(attempt.isBlockedAt(duringTheBlock)).as("refused").isTrue();
		assertThat(attempt).as("the state").isEqualTo(block);
	}

	@Test
	void afterAttemptGrantsTheAttemptWithTheCountOneWhenTheBlockEnded() {
		TotpBlock ended = new TotpBlock(0, NOW.plus(FIFTEEN_MINUTES));
		Instant afterTheBlock = NOW.plus(FIFTEEN_MINUTES).plusSeconds(1);

		TotpBlock attempt = ended.afterAttempt(DEFAULT_LIMIT, afterTheBlock);

		assertThat(attempt.isBlockedAt(afterTheBlock)).as("refused").isFalse();
		assertThat(attempt.wrongCodes()).as("the count").isEqualTo(1);
	}

	@Test
	void afterWrongCodeKeepsTheStateWhenTheCountOfTheAttemptIsBelowTheLimit() {
		TotpBlock attempt = new TotpBlock(3, null);

		TotpBlock afterTheWrongCode = attempt.afterWrongCode(DEFAULT_LIMIT, NOW);

		assertThat(afterTheWrongCode).as("the state").isEqualTo(attempt);
		assertThat(afterTheWrongCode.isBlockedAt(NOW)).as("blocked").isFalse();
	}

	@Test
	void afterWrongCodeStartsTheBlockForFifteenMinutesWhenTheCountOfTheAttemptIsAtTheLimit() {
		TotpBlock afterTheWrongCode = new TotpBlock(DEFAULT_LIMIT, null).afterWrongCode(DEFAULT_LIMIT, NOW);

		assertThat(afterTheWrongCode.isBlockedAt(NOW)).as("blocked at the wrong code").isTrue();
		assertThat(afterTheWrongCode.wrongCodes()).as("the count").isZero();
		assertThat(afterTheWrongCode.isBlockedAt(NOW.plus(FIFTEEN_MINUTES).minusSeconds(1)))
			.as("blocked 1 second before the end of the 15 minutes").isTrue();
		assertThat(afterTheWrongCode.isBlockedAt(NOW.plus(FIFTEEN_MINUTES).plusSeconds(1)))
			.as("blocked 1 second after the 15 minutes").isFalse();
	}

	@Test
	void afterWrongCodeStartsTheBlockWhenTheCountOfTheAttemptIsAboveALoweredLimit() {
		TotpBlock afterTheWrongCode = new TotpBlock(3, null).afterWrongCode(2, NOW);

		assertThat(afterTheWrongCode.isBlockedAt(NOW)).isTrue();
	}

	@Test
	void afterWrongCodeStartsTheBlockAtTheFirstWrongCodeWhenTheLimitIsOne() {
		TotpBlock attempt = NO_WRONG_CODE.afterAttempt(1, NOW);
		assertThat(attempt.isBlockedAt(NOW)).as("the first attempt refused").isFalse();

		TotpBlock afterTheWrongCode = attempt.afterWrongCode(1, NOW);

		assertThat(afterTheWrongCode.isBlockedAt(NOW)).as("blocked after the first wrong code").isTrue();
	}

	@Test
	void afterWrongCodeStartsTheBlockOnlyAtTheTenthWrongCodeWhenTheLimitIsTen() {
		TotpBlock state = NO_WRONG_CODE;
		for (int wrong = 1; wrong <= 9; wrong++) {
			state = state.afterAttempt(10, NOW);
			assertThat(state.isBlockedAt(NOW)).as("attempt %d refused", wrong).isFalse();
			state = state.afterWrongCode(10, NOW);
			assertThat(state.isBlockedAt(NOW)).as("blocked after wrong code %d", wrong).isFalse();
		}
		TotpBlock tenthAttempt = state.afterAttempt(10, NOW);
		assertThat(tenthAttempt.isBlockedAt(NOW)).as("attempt 10 refused").isFalse();

		TotpBlock afterTheTenthWrongCode = tenthAttempt.afterWrongCode(10, NOW);

		assertThat(afterTheTenthWrongCode.isBlockedAt(NOW)).as("blocked after wrong code 10").isTrue();
	}

	@Test
	void afterWrongCodeStartsTheBlockOnlyForTheAttemptThatReachedTheLimitWhenFiveAttemptsRunAtTheSameTime() {
		// 5 requests take their attempts 1 after the other before any of them compares its code.
		List<TotpBlock> attempts = new ArrayList<>();
		TotpBlock stored = NO_WRONG_CODE;
		for (int request = 1; request <= DEFAULT_LIMIT; request++) {
			stored = stored.afterAttempt(DEFAULT_LIMIT, NOW);
			assertThat(stored.isBlockedAt(NOW)).as("attempt %d refused", request).isFalse();
			attempts.add(stored);
		}
		assertThat(stored.afterAttempt(DEFAULT_LIMIT, NOW).isBlockedAt(NOW)).as("attempt 6 refused").isTrue();

		List<Boolean> blockedAfterTheWrongCode = attempts.stream()
			.map(attempt -> attempt.afterWrongCode(DEFAULT_LIMIT, NOW).isBlockedAt(NOW))
			.toList();

		assertThat(blockedAfterTheWrongCode).as("blocked after the wrong code of attempt 1 to 5")
			.containsExactly(false, false, false, false, true);
	}

}
