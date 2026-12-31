package io.opencelium.core.workflow.shared;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The number of bytes of a JSON value as a JSON text in UTF-8 without spaces. Each case names the JSON text, so a reader
 * can count its bytes. A value is larger than each limit below this number, and not larger than the number itself.
 */
class JsonSizeTest {

	@ParameterizedTest(name = "{0}")
	@MethodSource("values")
	void isLargerThanGivesTrueOnlyBelowTheNumberOfBytesWhenTheValueHasThisJsonText(String jsonText, Object value,
			int bytes) {
		assertThat(JsonSize.isLargerThan(bytes, value)).as("larger than %s bytes", bytes).isFalse();
		assertThat(JsonSize.isLargerThan(bytes - 1, value)).as("larger than %s bytes", bytes - 1).isTrue();
	}

	static Stream<Arguments> values() {
		Map<String, Object> object = new LinkedHashMap<>();
		object.put("a", 1);
		object.put("\u00fc\"", List.of(true, false));
		return Stream.of(arguments("{}", Map.of(), 2), arguments("[]", List.of(), 2), arguments("\"\"", "", 2),
				arguments("[null]", Arrays.asList((Object) null), 6), arguments("[1,-2,30]", List.of(1, -2, 30), 9),
				arguments("1.50", new BigDecimal("1.50"), 4),
				arguments("{\"a\":1,\"\u00fc\\\"\":[true,false]}", object, 27),
				arguments("a text with the quote and the backslash, each with a backslash before it", "\"\\", 6),
				arguments("a text with \\b, \\t, \\n, \\f and \\r", "\b\t\n\f\r", 12),
				arguments("a text with \\u0000 and \\u001F", "\u0000\u001f", 14),
				arguments("a text with a slash and the character U+007F, which have no escape sequence", "/\u007f", 4),
				arguments("a text with a character of 2 bytes", "\u00fc", 4),
				arguments("a text with a character of 3 bytes", "\u20ac", 5),
				arguments("a text with a character of 4 bytes", "\ud83d\ude00", 6));
	}

	/** A patch can make such a value from small ones, and a count with recursion overflows the stack. */
	@Test
	void isLargerThanGivesTheSizeWhenTheValueHas100000Levels() {
		List<Object> value = new ArrayList<>();
		for (int level = 1; level < 100_000; level++) {
			value = new ArrayList<>(List.of(value));
		}

		assertThat(JsonSize.isLargerThan(200_000, value)).isFalse();
		assertThat(JsonSize.isLargerThan(199_999, value)).isTrue();
	}

}
