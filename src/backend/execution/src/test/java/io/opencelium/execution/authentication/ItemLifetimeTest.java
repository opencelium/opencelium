package io.opencelium.execution.authentication;

import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import io.opencelium.common.invoker.ConfigItem;
import io.opencelium.execution.path.InvokerPath;
import io.opencelium.execution.request.RequestOutcome;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The lifetime of a step item is a number of seconds of the invoker from 1, or a step reference to the response of the
 * step of the item. A lifetime of a text that is no step reference, of another step, or below 1 is none: the check of an
 * invoker refuses it, and the run keeps no value for it. The number that the response gives is a whole number from 1 to
 * 2147483647, written with digits only and without a 0 at the start; each other text gives no lifetime.
 */
class ItemLifetimeTest {

	private static final InvokerPath EXPIRES_IN = InvokerPath.parse("body.$.expires_in");

	@Test
	void ofGivesTheNumberOfSecondsWhenTheLifetimeOfTheItemIsANumber() {
		Optional<ItemLifetime> lifetime = ItemLifetime.of(stepItem(3600), "login");

		assertEquals(Optional.of(new ItemLifetime.Seconds(3600)), lifetime);
	}

	@Test
	void ofGivesThePathWhenTheLifetimeOfTheItemIsAStepReferenceToItsStep() {
		Optional<ItemLifetime> lifetime = ItemLifetime.of(stepItem("{#login.body.$.expires_in}"), "login");

		assertEquals(Optional.of(new ItemLifetime.FromResponse(EXPIRES_IN)), lifetime);
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("lifetimesWithoutAMeaning")
	void ofGivesNoLifetimeWhenTheLifetimeIsNoNumberFromOneAndNoStepReferenceToTheStepOfTheItem(String form,
			Object lifetime) {
		assertEquals(Optional.empty(), ItemLifetime.of(stepItem(lifetime), "login"));
	}

	static Stream<Arguments> lifetimesWithoutAMeaning() {
		return Stream.of(arguments("no lifetime", null), arguments("0", 0), arguments("a negative number", -5),
				arguments("a text", "soon"), arguments("a step reference to another step", "{#exchange.body.$.expires_in}"),
				arguments("a step reference with text around it", "x{#login.body.$.expires_in}"));
	}

	@Test
	void secondsInGivesTheNumberOfSecondsWhenTheLifetimeIsFixed() {
		assertEquals(OptionalInt.of(60), new ItemLifetime.Seconds(60).secondsIn(outcomeWithout()));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("wholeNumbers")
	void secondsInGivesTheNumberWhenTheResponseGivesAWholeNumberFrom1To2147483647(String text, int seconds) {
		OptionalInt result = new ItemLifetime.FromResponse(EXPIRES_IN).secondsIn(outcomeWith(text));

		assertEquals(OptionalInt.of(seconds), result);
	}

	static Stream<Arguments> wholeNumbers() {
		return Stream.of(arguments("1", 1), arguments("120", 120), arguments("3600", 3600),
				arguments("2147483647", Integer.MAX_VALUE));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("textsWithoutAWholeNumber")
	void secondsInGivesNoNumberWhenTheResponseGivesNoWholeNumberFrom1To2147483647(String text) {
		assertEquals(OptionalInt.empty(), new ItemLifetime.FromResponse(EXPIRES_IN).secondsIn(outcomeWith(text)));
	}

	static Stream<Arguments> textsWithoutAWholeNumber() {
		return Stream.of(arguments(""), arguments("0"), arguments("-1"), arguments("+5"), arguments("007"),
				arguments("2147483648"), arguments("99999999999"), arguments("1.5"), arguments("3600.0"),
				arguments("1e3"), arguments("soon"), arguments(" 60"), arguments("true"));
	}

	@Test
	void secondsInGivesNoNumberWhenTheResponseHasNoTextForThePath() {
		assertEquals(OptionalInt.empty(), new ItemLifetime.FromResponse(EXPIRES_IN).secondsIn(outcomeWithout()));
	}

	private static RequestOutcome outcomeWith(String text) {
		return new RequestOutcome(null, 200, Map.of(EXPIRES_IN, text));
	}

	private static RequestOutcome outcomeWithout() {
		return new RequestOutcome(null, 200);
	}

	private static ConfigItem stepItem(Object lifetime) {
		return new ConfigItem("accessToken", "private", null, null, lifetime, "{#login.body.$.access_token}");
	}

}
