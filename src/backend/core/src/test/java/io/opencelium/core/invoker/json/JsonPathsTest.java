package io.opencelium.core.invoker.json;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import io.opencelium.common.invoker.InvokerFormat;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The JSONPath of an element path of the check result, for an error of a change: the path of the part in the JSON
 * form, in the dot form with array indexes from 0. The JSON form has the names of the XML form:
 * <ul>
 * <li>An attribute is a field of its object, and an element with only a text is a field of its parent.</li>
 * <li>A list element is an array with its name, so its child at the position n is the element n - 1 of the array. An
 * attribute of a list element is a field of the parent object, for example {@code test}.</li>
 * <li>A child element that repeats without a list element is an array with the plural name: {@code fields} and
 * {@code errorIfs}.</li>
 * <li>The element {@code body} is the field {@code schema}.</li>
 * <li>An authentication step is an element of the array {@code authentication}.</li>
 * </ul>
 * The path of a missing element has no position, and it gives the field of the element; for a missing child of a list
 * element, the array of the list element. The path of an unknown element
 * or attribute gives the field with its name.
 */
class JsonPathsTest {

	private static final InvokerFormat FORMAT = InvokerFormat.version1();

	@Test
	void ofGivesTheRootOfTheJsonFormWhenThePathIsTheRootElement() {
		assertThat(JsonPaths.of(FORMAT, "/invoker")).isEqualTo("$");
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource({ "/invoker/@formatVersion, $.formatVersion", "/invoker/name, $.name",
			"/invoker/description, $.description", "/invoker/operations/operation[1]/request/@method, "
					+ "$.operations[0].request.method",
			"/invoker/operations/operation[1]/pagination/@param, $.operations[0].pagination.param" })
	void ofGivesAFieldOfTheObjectWhenThePathNamesAnAttributeOrAnElementWithOnlyAText(String elementPath,
			String jsonPath) {
		assertThat(JsonPaths.of(FORMAT, elementPath)).isEqualTo(jsonPath);
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource({ "/invoker/tags/tag[2], $.tags[1]", "/invoker/config/item[3], $.config[2]",
			"/invoker/config/item[3]/@lifetime, $.config[2].lifetime",
			"/invoker/operations/operation[2]/@id, $.operations[1].id",
			"/invoker/operations/operation[2]/request/headers/header[1], $.operations[1].request.headers[0]",
			"/invoker/operations/operation[1]/request/params/param[2]/items/@type, "
					+ "$.operations[0].request.params[1].items.type",
			"/invoker/operations/operation[1]/responses/response[2]/headers/header[1], "
					+ "$.operations[0].responses[1].headers[0]" })
	void ofGivesTheArrayIndexFromZeroWhenAListElementHoldsTheElement(String elementPath, String jsonPath) {
		assertThat(JsonPaths.of(FORMAT, elementPath)).isEqualTo(jsonPath);
	}

	@Test
	void ofGivesTheFieldOfTheParentObjectWhenThePathNamesTheAttributeOfAListElement() {
		assertThat(JsonPaths.of(FORMAT, "/invoker/operations/@test")).isEqualTo("$.test");
	}

	@Test
	void ofGivesTheArrayWithTheNameOfTheListElementWhenThePathNamesTheListElement() {
		assertThat(JsonPaths.of(FORMAT, "/invoker/operations")).isEqualTo("$.operations");
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource({ "/invoker/operations/operation[2]/request/body/field[2]/field[1]/@name, "
			+ "$.operations[1].request.schema.fields[1].fields[0].name",
			"/invoker/operations/operation[1]/request/body/items/field[3], $.operations[0].request.schema.items.fields[2]",
			"/invoker/operations/operation[1]/responses/response[1]/errorIf[2]/@path, "
					+ "$.operations[0].responses[0].errorIfs[1].path" })
	void ofGivesTheArrayWithThePluralNameWhenTheElementRepeatsWithoutAListElement(String elementPath,
			String jsonPath) {
		assertThat(JsonPaths.of(FORMAT, elementPath)).isEqualTo(jsonPath);
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource({ "/invoker/operations/operation[2]/request/body, $.operations[1].request.schema",
			"/invoker/operations/operation[1]/responses/response[1]/body/@contentType, "
					+ "$.operations[0].responses[0].schema.contentType" })
	void ofGivesTheFieldSchemaWhenThePathNamesTheElementBody(String elementPath, String jsonPath) {
		assertThat(JsonPaths.of(FORMAT, elementPath)).isEqualTo(jsonPath);
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource({ "/invoker/authentication/operation[2]/@id, $.authentication[1].id",
			"/invoker/authentication/operation[2]/request/headers/header[1], $.authentication[1].request.headers[0]",
			"/invoker/authentication/operation[1]/request/body/field[2], "
					+ "$.authentication[0].request.schema.fields[1]" })
	void ofGivesTheArrayAuthenticationWhenThePathIsInAnAuthenticationStep(String elementPath, String jsonPath) {
		assertThat(JsonPaths.of(FORMAT, elementPath)).isEqualTo(jsonPath);
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource({ "/invoker/config, $.config", "/invoker/operations/operation[1]/request, $.operations[0].request",
			"/invoker/authentication/operation, $.authentication" })
	void ofGivesTheFieldOfTheElementWhenThePathNamesAMissingElement(String elementPath, String jsonPath) {
		assertThat(JsonPaths.of(FORMAT, elementPath)).isEqualTo(jsonPath);
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource({ "/invoker/operations/operation[1]/color, $.operations[0].color",
			"/invoker/operations/operation[1]/@color, $.operations[0].color" })
	void ofGivesTheFieldWithTheNameWhenThePathNamesAnUnknownElementOrAttribute(String elementPath, String jsonPath) {
		assertThat(JsonPaths.of(FORMAT, elementPath)).isEqualTo(jsonPath);
	}

}
