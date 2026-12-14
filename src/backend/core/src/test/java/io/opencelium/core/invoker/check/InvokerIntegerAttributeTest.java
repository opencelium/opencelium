package io.opencelium.core.invoker.check;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.core.invoker.model.CheckResult;
import io.opencelium.core.settings.SettingReader;
import io.opencelium.core.testsupport.fixture.InvokerFiles;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;
import static org.mockito.Mockito.mock;

/**
 * An attribute with a whole number is written with digits only, without a sign and without a leading zero, except for
 * 0, and it is in the range of {@code int32}. The attribute {@code formatVersion} accepts exactly {@code 1}: neither
 * {@code +1} nor {@code 01}.
 */
class InvokerIntegerAttributeTest {

	private static final String ROOT_TAG = "<invoker formatVersion=\"1\">";

	private static final String BODY_FIELD = "<field name=\"subject\" type=\"string\" required=\"true\"/>";

	private final InvokerCheckService check = new InvokerCheckService(mock(SettingReader.class),
			new InvokerFileParser());

	@ParameterizedTest(name = "formatVersion=\"{0}\"")
	@ValueSource(strings = { "+1", "01", "001", "1.0", "-1", " 1", "2" })
	void checkGivesInvalidValueAtTheFormatVersionWhenTheTextIsNotExactlyOne(String version) {
		String file = InvokerFiles.example().replace(ROOT_TAG, "<invoker formatVersion=\"" + version + "\">");

		assertThat(errorsOf(file)).containsExactly("1 /invoker/@formatVersion invalid-value");
	}

	/**
	 * The structure accepts each such text, so it has no invalid value. The array has 1 indexed field, so only the
	 * index 0 is correct: a larger index breaks the rule of the indexes.
	 */
	@ParameterizedTest(name = "index=\"{0}\"")
	@MethodSource("wholeNumberIndexes")
	void checkGivesNoInvalidValueWhenTheIndexOfAFieldIsAWholeNumberWithoutASignAndALeadingZero(String index,
			List<String> errors) {
		assertThat(errorsOf(withIndexedField(index))).containsExactlyElementsOf(errors);
	}

	static Stream<Arguments> wholeNumberIndexes() {
		String invalidIndex = "31 /invoker/operations/operation[2]/request/body/field[1]/field[1]/@index invalid-index";
		return Stream.of(arguments("0", List.of()), arguments("7", List.of(invalidIndex)),
				arguments("10", List.of(invalidIndex)), arguments("2147483647", List.of(invalidIndex)));
	}

	@ParameterizedTest(name = "index=\"{0}\"")
	@MethodSource("invalidIndexes")
	void checkGivesInvalidValueAtTheIndexWhenTheTextIsNoWholeNumberOfDigitsInTheRangeOfInt32(String index) {
		assertThat(errorsOf(withIndexedField(index))).containsExactly(
				"31 /invoker/operations/operation[2]/request/body/field[1]/field[1]/@index invalid-value");
	}

	static Stream<Arguments> invalidIndexes() {
		return Stream.of("+1", "-1", "00", "01", "2147483648", "99999999999", "1.5", "one", "")
			.map(index -> arguments(index));
	}

	@Test
	void checkGivesTheIndexInTheJsonFormWhenTheIndexIsZero() {
		CheckResult result = check.check(withIndexedField("0").getBytes(StandardCharsets.UTF_8));

		assertThat(result.valid()).isTrue();
		assertThat(InvokerCheckController.CheckResponse.of(result).invoker().toString()).contains("index=0");
	}

	/**
	 * The first field of the body of the second request is an array, on the line 31, with 1 indexed field that has the
	 * index in place of a name, and with items: only an array has indexed fields.
	 */
	private static String withIndexedField(String index) {
		return InvokerFiles.example().replace(BODY_FIELD, "<field name=\"subject\" type=\"array\"><field index=\""
				+ index + "\" type=\"string\"/><items type=\"string\"/></field>");
	}

	private List<String> errorsOf(String file) {
		return check.check(file.getBytes(StandardCharsets.UTF_8)).errors().stream()
			.map(error -> error.line() + " " + error.path() + " " + error.code().code())
			.toList();
	}

}
