package io.opencelium.execution.testsupport.assertion;

import java.util.Optional;

import io.opencelium.execution.ocel.CalculationError;
import io.opencelium.execution.ocel.CalculationResult;
import io.opencelium.execution.ocel.CalculationResult.Calculated;
import io.opencelium.execution.ocel.CalculationResult.Failed;
import io.opencelium.execution.ocel.MissingReason;

import static io.opencelium.execution.testsupport.assertion.JsonAssertions.jsonOf;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

/** Compares the result of a calculation with literals. */
public final class CalculationAssertions {

	private CalculationAssertions() {
	}

	/** Asserts that the result is a value without the secret mark, whose compact JSON text is the literal. */
	public static void assertCalculated(String expectedJson, CalculationResult<?> result) {
		assertValue(expectedJson, false, result);
	}

	/** Asserts that the result is a value with the secret mark, whose compact JSON text is the literal. */
	public static void assertSecret(String expectedJson, CalculationResult<?> result) {
		assertValue(expectedJson, true, result);
	}

	/** Asserts that the result is this error at the index, without a reason, because the error is no missing value. */
	public static void assertFailed(CalculationError error, int position, CalculationResult<?> result) {
		assertError(error, position, Optional.empty(), result);
	}

	/** Asserts that the result is the error of a missing value at the index, with the reason of the run. */
	public static void assertMissing(MissingReason reason, int position, CalculationResult<?> result) {
		assertError(CalculationError.MISSING_VALUE, position, Optional.of(reason), result);
	}

	private static void assertValue(String expectedJson, boolean secret, CalculationResult<?> result) {
		Calculated<?> calculated = assertInstanceOf(Calculated.class, result);
		assertAll(() -> assertEquals(expectedJson, jsonOf(calculated.value())),
				() -> assertEquals(secret, calculated.secret(), "the secret mark"));
	}

	private static void assertError(CalculationError error, int position, Optional<MissingReason> reason,
			CalculationResult<?> result) {
		Failed<?> failed = assertInstanceOf(Failed.class, result);
		assertAll(() -> assertEquals(error, failed.error()),
				() -> assertEquals(position, failed.position(), "the position"),
				() -> assertEquals(reason, failed.reason(), "the reason"));
	}

}
