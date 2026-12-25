package io.opencelium.execution.path;

import java.io.StringWriter;
import java.io.Writer;
import java.math.BigDecimal;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import io.opencelium.execution.testsupport.fixture.JsonFixture;

import static io.opencelium.execution.testsupport.fixture.JsonFixture.listsInEachOther;
import static io.opencelium.execution.testsupport.fixture.JsonFixture.textOfListsInEachOther;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrowsExactly;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * A run has 1 writer of JSON texts. It writes the texts of the values that a run keeps, and also the texts of a caller
 * with its own limits, for example of a calculation. Only the numbers are different: a kept number can have an exponent,
 * and the caller gives the form of its numbers.
 * <p>
 * The caller gets the text in its parts, so its own limit can end the write of a large value.
 */
class RunJsonTest {

	private static final Function<Number, String> WITHOUT_EXPONENT = number -> new BigDecimal(number.toString())
		.toPlainString();

	/** Much less than the 1 million characters of the large values, and more than some parts of a text. */
	private static final int LIMIT = 50_000;

	@Test
	void writeGivesTheNumbersInTheFormOfTheCallerWhenAKeptTextHasAnExponent() {
		Object value = JsonFixture.valueOf("{\"b\": 1e3, \"a\": [1.50, 4711, 12345678901234567890]}");

		assertEquals("{\"b\":1000,\"a\":[1.50,4711,12345678901234567890]}", written(value));
		assertEquals(Optional.of("{\"b\":1E3,\"a\":[1.50,4711,12345678901234567890]}"), RunJson.textOf(value));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("valuesWithoutANumber")
	void writeGivesTheSameTextAsForAKeptValueWhenTheValueHasNoNumber(String description, Object value, String text) {
		assertEquals(text, written(value));
		assertEquals(Optional.of(text), RunJson.textOf(value));
	}

	static Stream<Arguments> valuesWithoutANumber() {
		return Stream.of(arguments("null", null, "null"), arguments("a boolean", true, "true"),
				arguments("a text", "a/\"b\"\n\u00FC", "\"a/\\\"b\\\"\\n\u00FC\""),
				arguments("a list", JsonFixture.valueOf("[[], null, \"a\"]"), "[[],null,\"a\"]"),
				arguments("an object", JsonFixture.valueOf("{\"b\": {}, \"a\": false}"), "{\"b\":{},\"a\":false}"));
	}

	@Test
	void writeGivesFalseOnlyWhenTheValueHasMoreThan1100Levels() {
		StringWriter text = new StringWriter();

		assertTrue(RunJson.write(listsInEachOther(1100), text, WITHOUT_EXPONENT), "1,100 levels");
		assertEquals(textOfListsInEachOther(1100), text.toString());
		assertFalse(RunJson.write(listsInEachOther(1101), new StringWriter(), WITHOUT_EXPONENT), "1,101 levels");
	}

	/** 1 of the values has 1 long text, and the other one has many short elements. */
	@Test
	void writeEndsWithTheExceptionOfTheCallerBeforeTheFullTextWhenTheTextIsAboveItsLimit() {
		assertEndsAtTheLimit("x".repeat(1_000_000));
		assertEndsAtTheLimit(Collections.nCopies(250_000, true));
	}

	/** The caller refuses a number before its text exists, because this text can fill the memory. */
	@Test
	void writeEndsWithTheExceptionOfTheCallerWhenItRefusesANumber() {
		Function<Number, String> refusing = _ -> {
			throw new RefusedNumberException();
		};

		assertThrowsExactly(RefusedNumberException.class,
				() -> RunJson.write(List.of("a", new BigDecimal("1e999999999")), new StringWriter(), refusing));
	}

	private static String written(Object value) {
		StringWriter text = new StringWriter();
		assertTrue(RunJson.write(value, text, WITHOUT_EXPONENT), "the text is complete");
		return text.toString();
	}

	private static void assertEndsAtTheLimit(Object value) {
		TextWithALimit text = new TextWithALimit();

		assertThrowsExactly(FullTextException.class, () -> RunJson.write(value, text, WITHOUT_EXPONENT));

		assertAll(() -> assertTrue(text.characters > LIMIT, "the write ended before the limit"),
				() -> assertTrue(text.characters < 2 * LIMIT,
						() -> "the caller got " + text.characters + " characters before its exception"));
	}

	/** Counts the characters, also those that it refuses. Each part above the limit gets an exception of its own. */
	private static final class TextWithALimit extends Writer {

		private int characters;

		@Override
		public void write(char[] buffer, int offset, int length) {
			characters += length;
			if (characters > LIMIT) {
				throw new FullTextException();
			}
		}

		@Override
		public void flush() {
			// The text is complete after each part.
		}

		@Override
		public void close() {
			// The text has no resource.
		}

	}

	private static final class FullTextException extends RuntimeException {

		private static final long serialVersionUID = 1L;

	}

	private static final class RefusedNumberException extends RuntimeException {

		private static final long serialVersionUID = 1L;

	}

}
