package io.opencelium.core.invoker.check;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import io.opencelium.core.invoker.model.CheckErrorCode;
import io.opencelium.core.invoker.model.CheckResult;
import io.opencelium.core.settings.SettingReader;
import io.opencelium.core.testsupport.fixture.InvokerFiles;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * A text of only spaces, tabs and line breaks is no text in each element, also in an element without a child element:
 * an element that is written on 2 lines has no value. A string keeps its text as it is, when it has a character other
 * than these. The spaces and line breaks around an integer, a number and a boolean are no part of the value, as in XML
 * Schema.
 */
class InvokerWhitespaceTest {

	private static final JsonMapper EXACT = JsonMapper.builder()
		.enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
		.build();

	private final InvokerCheckService check = new InvokerCheckService(mock(SettingReader.class),
			new InvokerFileParser());

	@Test
	void checkGivesAFieldWithoutAValueWhenAnObjectFieldIsWrittenOnTwoLines() {
		String file = InvokerFiles.example()
			.replace("<field name=\"subject\" type=\"string\" required=\"true\"/>",
					"<field name=\"subject\" type=\"object\">\n          </field>");

		JsonNode field = invokerOf(file).at("/operations/1/request/schema/fields/0");

		assertThat(field.path("type").asString()).isEqualTo("object");
		assertThat(field.has("value")).as("the field has a value").isFalse();
	}

	@Test
	void checkGivesTheIntegerWhenTheTextOfAnIntegerParameterIsOnItsOwnLine() {
		String file = InvokerFiles.example()
			.replace("format=\"int64\">1</param>", "format=\"int64\">\n            50\n          </param>");

		JsonNode parameter = invokerOf(file).at("/operations/0/request/params/0");

		assertThat(parameter.path("value").decimalValue()).isEqualByComparingTo(new BigDecimal("50"));
	}

	@Test
	void checkGivesAnItemWithoutAValueWhenAProtectedItemIsWrittenOnTwoLines() {
		String file = InvokerFiles.example().replace("<item name=\"apiKey\" access=\"protected\" required=\"true\"/>",
				"<item name=\"apiKey\" access=\"protected\" required=\"true\">\n    </item>");

		JsonNode item = invokerOf(file).at("/config/1");

		assertThat(item.path("name").asString()).isEqualTo("apiKey");
		assertThat(item.has("value")).as("the item has a value").isFalse();
	}

	@ParameterizedTest(name = "\"{0}\"")
	@ValueSource(strings = { "\n  ", "   " })
	void checkGivesAHeaderWithoutAValueWhenTheTextOfTheHeaderHasOnlySpacesAndLineBreaks(String text) {
		String file = InvokerFiles.example().replace("<header name=\"X-Api-Key\">{apiKey}</header>",
				"<header name=\"X-Api-Key\">" + text + "</header>");

		JsonNode header = invokerOf(file).at("/operations/0/request/headers/0");

		assertThat(header.has("value")).as("the header has a value").isFalse();
	}

	@Test
	void checkKeepsTheSpacesAroundTheValueWhenTheTextOfAHeaderHasACharacterOtherThanSpaces() {
		String file = InvokerFiles.example().replace("<header name=\"X-Api-Key\">{apiKey}</header>",
				"<header name=\"X-Api-Key\">\n  {apiKey}\n</header>");

		JsonNode header = invokerOf(file).at("/operations/0/request/headers/0");

		assertThat(header.path("value").asString()).isEqualTo("\n  {apiKey}\n");
	}

	@Test
	void checkGivesTheEmptyNameErrorWhenTheNameHasOnlySpaces() {
		String file = InvokerFiles.example().replace("<name>Example Desk</name>", "<name>   </name>");

		CheckResult result = check.check(file.getBytes(StandardCharsets.UTF_8));

		assertThat(result.errors()).singleElement().satisfies(error -> {
			assertThat(error.path()).isEqualTo("/invoker/name");
			assertThat(error.code()).isEqualTo(CheckErrorCode.INVALID_VALUE);
		});
	}

	/** The JSON form of the file, which must be valid. */
	private JsonNode invokerOf(String file) {
		CheckResult result = check.check(file.getBytes(StandardCharsets.UTF_8));
		assertThat(result.errors()).as("the errors of the file").isEmpty();
		return EXACT.readTree(EXACT.writeValueAsString(InvokerCheckController.CheckResponse.of(result))).get("invoker");
	}

}
