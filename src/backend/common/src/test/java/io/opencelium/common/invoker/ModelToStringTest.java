package io.opencelium.common.invoker;

import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * A log line can show the text of a record, for example when Spring writes the body of a response to the log. A value
 * of an invoker file can be a credential: the text and the lifetime of an item, the default value of a header, a
 * parameter or a field, the text and the path of an error condition, for example a filter in the path, and the text of
 * a refusal rule. The text of a record that carries such a value shows a mask in its place, and the text of a record
 * that holds such a record, for example an operation, shows no value either.
 */
class ModelToStringTest {

	@ParameterizedTest(name = "{0}")
	@MethodSource("recordsWithAValue")
	void toStringShowsNoPartOfTheValueWhenTheRecordCarriesAValueOfTheFile(String form, String marker, Object model) {
		assertFalse(model.toString().contains(marker), "The text of the record shows the value: " + model);
		assertTrue(model.toString().contains("****"), "The text of the record shows no mask: " + model);
	}

	static Stream<Arguments> recordsWithAValue() {
		String marker = "ocMarker" + UUID.randomUUID().toString().replace("-", "");
		ConfigItem item = new ConfigItem("url", "public", true, null, marker, marker);
		Header header = new Header("X-Api-Key", true, marker);
		Parameter parameter = new Parameter("id", "query", "string", null, null, null, null, null, marker);
		Field field = new Field("subject", null, "string", null, null, null, null, null, marker);
		ErrorCondition equals = new ErrorCondition("body.$.error", null, marker, null);
		ErrorCondition contains = new ErrorCondition(null, null, null, marker);
		ErrorCondition path = new ErrorCondition("body.$.errors[?(@.user == '" + marker + "')]", true, null, null);
		RefusalRule rule = new RefusalRule("200", marker);
		Body body = new Body("application/json", null, null, List.of(field), null);
		Request request = new Request("GET", "https://desk.example.com", List.of(parameter), List.of(header), body);
		Operation operation = new Operation("get", "Get", null, request, null,
				List.of(new Response("200", List.of(header), body, List.of(equals, contains, path))));
		return Stream.of(arguments("a config item", marker, item), arguments("a header", marker, header),
				arguments("a parameter", marker, parameter), arguments("a field", marker, field),
				arguments("an error condition with equals", marker, equals),
				arguments("an error condition with contains", marker, contains),
				arguments("an error condition with a path", marker, path), arguments("a refusal rule", marker, rule),
				arguments("an invoker with each of them", marker,
						new Invoker(1, "Desk", null, null, null, null, List.of(item), List.of(operation), List.of(rule),
								null, List.of(operation))));
	}

}
