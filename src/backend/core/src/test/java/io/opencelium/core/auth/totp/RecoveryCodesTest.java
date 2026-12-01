package io.opencelium.core.auth.totp;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A confirmed TOTP setup gets 10 recovery codes of 10 digits each. The codes are random: each set is new, and each
 * code can begin with each digit, so that a code has 10,000,000,000 possible values.
 */
class RecoveryCodesTest {

	private static final int CODES = 10;

	/** With 1,000 random codes, the chance that 1 of the 10 digits is never the first digit is below 1 in 10^44. */
	private static final int SETS_FOR_THE_FIRST_DIGIT = 100;

	private final RecoveryCodes recoveryCodes = new RecoveryCodes();

	@Test
	void generateGivesTenCodes() {
		assertThat(recoveryCodes.generate()).hasSize(CODES);
	}

	@Test
	void generateGivesCodesOfTenDigits() {
		assertThat(recoveryCodes.generate()).allSatisfy(code -> assertThat(code).matches("[0-9]{10}"));
	}

	@Test
	void generateGivesDistinctCodes() {
		assertThat(recoveryCodes.generate()).doesNotHaveDuplicates();
	}

	@Test
	void generateGivesANewSetOfCodesWhenItIsCalledAgain() {
		List<String> first = recoveryCodes.generate();

		List<String> second = recoveryCodes.generate();

		assertThat(second).as("the codes of the second call").doesNotContainAnyElementsOf(first);
	}

	@Test
	void generateBeginsACodeWithEachDigitWhenItIsCalledManyTimes() {
		Set<Character> firstDigits = new HashSet<>();
		for (int set = 0; set < SETS_FOR_THE_FIRST_DIGIT; set++) {
			recoveryCodes.generate().forEach(code -> firstDigits.add(code.charAt(0)));
		}

		assertThat(firstDigits).containsExactlyInAnyOrder('0', '1', '2', '3', '4', '5', '6', '7', '8', '9');
	}

}
