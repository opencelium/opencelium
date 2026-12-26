package io.opencelium.execution.ocel;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import io.opencelium.execution.ocel.CalculationResult.Calculated;
import io.opencelium.execution.ocel.CalculationResult.Failed;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

/**
 * A node reads a JSON text, for example the result of a script, in the limits of a calculation. The value keeps each JSON
 * type and has no secret mark.
 */
class CalculationJsonTextTest {

	private static final CalculationLimits LIMITS = new CalculationLimits(10, 5);

	private final Calculation calculation = new Calculation();

	@Test
	void valueOfJsonKeepsEachJsonTypeWhenTheTextIsAJsonValue() {
		Calculated<?> result = assertInstanceOf(Calculated.class,
				calculation.valueOfJson("{ \"open\": true, \"tags\": [ \"new\", 7 ] }", LIMITS));

		assertEquals(Map.of("open", true, "tags", List.of("new", 7)), result.value());
	}

	@Test
	void valueOfJsonGivesAboveLimitWhenANumberHasMoreThan1000Digits() {
		assertEquals(CalculationError.ABOVE_LIMIT, assertInstanceOf(Failed.class,
				calculation.valueOfJson("7".repeat(1_001), LIMITS)).error());
	}

	@Test
	void valueOfJsonGivesIncorrectValueWhenTheTextIsNoJsonValue() {
		assertEquals(CalculationError.INCORRECT_VALUE,
				assertInstanceOf(Failed.class, calculation.valueOfJson("{ \"open\": ", LIMITS)).error());
	}

}
