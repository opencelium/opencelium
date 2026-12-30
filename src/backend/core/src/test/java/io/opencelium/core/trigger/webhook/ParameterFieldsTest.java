package io.opencelium.core.trigger.webhook;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.core.trigger.shared.FieldError;
import io.opencelium.core.trigger.shared.FieldProblem;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

class ParameterFieldsTest {

	private static final String PARAMETERS = "parameters";

	private static final String HALF_OF_A_SURROGATE_PAIR = "$['\ud800']";

	@ParameterizedTest(name = "{0}, {2}")
	@CsvSource({ "body, $.ticket.id, text, BODY, TEXT", "body, $.ticket.id, number, BODY, NUMBER",
			"body, $.tickets[0].urgent, boolean, BODY, BOOLEAN", "body, $, object, BODY, OBJECT",
			"body, $['ticket']['labels'], array, BODY, ARRAY", "query, $.host, text, QUERY, TEXT",
			"query, $['ticket.id'], number, QUERY, NUMBER", "query, $.urgent, boolean, QUERY, BOOLEAN" })
	void examineGivesTheParameterWhenItsTypeIsPermittedForItsPlace(String in, String path, String type,
			ParameterPlace expectedPlace, ParameterType expectedType) {
		Map<String, @Nullable Object> entry = entry(in, path, type);
		entry.put("required", true);

		ParameterFields fields = ParameterFields.examine(List.of(entry));

		assertThat(fields.errors()).as("errors").isEmpty();
		assertThat(fields.parameters()).as("parameters")
			.containsExactly(new ExpectedParameter(expectedPlace, path, expectedType, true));
	}

	@Test
	void examineGivesAParameterThatIsNotRequiredWhenTheEntryDoesNotSayIt() {
		Map<String, @Nullable Object> withNull = entry("query", "$.count", "number");
		withNull.put("required", null);

		ParameterFields fields = ParameterFields.examine(List.of(entry("body", "$.ticket.id", "number"), withNull));

		assertThat(fields.errors()).as("errors").isEmpty();
		assertThat(fields.parameters()).as("parameters")
			.containsExactly(new ExpectedParameter(ParameterPlace.BODY, "$.ticket.id", ParameterType.NUMBER, false),
					new ExpectedParameter(ParameterPlace.QUERY, "$.count", ParameterType.NUMBER, false));
	}

	@Test
	void examineGivesNoParameterWhenTheBodyHasNone() {
		ParameterFields expected = new ParameterFields(List.of(), List.of());

		assertThat(ParameterFields.examine(null)).as("without the field").isEqualTo(expected);
		assertThat(ParameterFields.examine(List.of())).as("with an empty list").isEqualTo(expected);
	}

	@ParameterizedTest(name = "{0}: {1}")
	@MethodSource("incorrectFields")
	void examineNamesTheFieldOfTheEntryWhenItIsIncorrect(String field, @Nullable Object value, FieldProblem problem) {
		Map<String, @Nullable Object> entry = entry("body", "$.ticket.id", "number");
		entry.put(field, value);

		assertThat(ParameterFields.examine(List.of(entry)).errors())
			.containsExactly(new FieldError("parameters[0]." + field, problem));
	}

	static Stream<Arguments> incorrectFields() {
		return Stream.of(arguments("in", null, FieldProblem.MISSING_FIELD),
				arguments("path", null, FieldProblem.MISSING_FIELD), arguments("type", null, FieldProblem.MISSING_FIELD),
				arguments("in", 5, FieldProblem.WRONG_TYPE), arguments("path", 5, FieldProblem.WRONG_TYPE),
				arguments("type", List.of("number"), FieldProblem.WRONG_TYPE),
				arguments("required", "true", FieldProblem.WRONG_TYPE), arguments("in", "header", FieldProblem.WRONG_FORM),
				arguments("in", "BODY", FieldProblem.WRONG_FORM), arguments("type", "integer", FieldProblem.WRONG_FORM),
				arguments("type", "Number", FieldProblem.WRONG_FORM),
				arguments("colour", "red", FieldProblem.UNKNOWN_FIELD));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "in", "path", "type" })
	void examineNamesTheFieldOfTheEntryWhenItIsNecessaryAndAbsent(String field) {
		Map<String, @Nullable Object> entry = entry("body", "$.ticket.id", "number");
		entry.remove(field);

		assertThat(ParameterFields.examine(List.of(entry)).errors())
			.containsExactly(new FieldError("parameters[0]." + field, FieldProblem.MISSING_FIELD));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "", "ticket.id", "body.$.ticket.id", "$.tickets[", "$.tickets[*].id", "$.ticket.*", "$..id",
			"$.tickets[?(@.id == 5)]", "$.tickets[0:2]", "$.tickets[0,1]", "$['id','title']", "$.tickets.length()",
			HALF_OF_A_SURROGATE_PAIR })
	void examineNamesThePathWhenItDoesNotName1PlaceOrTheDatabaseCannotKeepIt(String path) {
		assertThat(ParameterFields.examine(List.of(entry("body", path, "text"))).errors()).as("in the body")
			.containsExactly(new FieldError("parameters[0].path", FieldProblem.WRONG_FORM));
		assertThat(ParameterFields.examine(List.of(entry("query", path, "text"))).errors()).as("in the query")
			.containsExactly(new FieldError("parameters[0].path", FieldProblem.WRONG_FORM));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "$", "$.ticket.id", "$['ticket']['id']", "$.tag[0]", "$[0]" })
	void examineNamesThePathOnlyInTheQueryWhenItIsNot1Name(String path) {
		assertThat(ParameterFields.examine(List.of(entry("query", path, "text"))).errors()).as("in the query")
			.containsExactly(new FieldError("parameters[0].path", FieldProblem.WRONG_FORM));
		assertThat(ParameterFields.examine(List.of(entry("body", path, "text"))).errors()).as("in the body").isEmpty();
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "object", "array" })
	void examineNamesTheTypeWhenAValueOfTheQueryCannotHaveIt(String type) {
		assertThat(ParameterFields.examine(List.of(entry("query", "$.ticket", type))).errors())
			.containsExactly(new FieldError("parameters[0].type", FieldProblem.WRONG_FORM));
	}

	@Test
	void examineNamesEachIncorrectFieldWithTheNumberOfItsEntryWhenTheListHasMoreThan1() {
		Map<String, @Nullable Object> second = entry("header", "$.ticket.id", "number");
		second.put("colour", "red");

		ParameterFields fields = ParameterFields.examine(
				List.of(entry("body", "$.ticket.id", "number"), second, entry("query", "$.count", "array")));

		assertThat(fields.errors()).containsExactlyInAnyOrder(
				new FieldError("parameters[1].in", FieldProblem.WRONG_FORM),
				new FieldError("parameters[1].colour", FieldProblem.UNKNOWN_FIELD),
				new FieldError("parameters[2].type", FieldProblem.WRONG_FORM));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("valuesThatAreNoList")
	void examineNamesTheParametersWhenTheValueIsNoList(Object value) {
		assertThat(ParameterFields.examine(value).errors())
			.containsExactly(new FieldError(PARAMETERS, FieldProblem.WRONG_TYPE));
	}

	static Stream<Object> valuesThatAreNoList() {
		return Stream.of("$.ticket.id", 5, true, Map.of("in", "body", "path", "$.ticket.id", "type", "number"));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("entriesThatAreNoObject")
	void examineNamesTheEntryWhenItIsNoObject(@Nullable Object entry) {
		List<@Nullable Object> entries = new ArrayList<>(List.of(entry("body", "$.ticket.id", "number")));
		entries.add(entry);

		assertThat(ParameterFields.examine(entries).errors())
			.containsExactly(new FieldError("parameters[1]", FieldProblem.WRONG_TYPE));
	}

	static Stream<@Nullable Object> entriesThatAreNoObject() {
		return Stream.of("$.ticket.id", 5, List.of(), null);
	}

	@Test
	void examineGivesEachParameterWhenTheListHas100() {
		ParameterFields fields = ParameterFields.examine(entries(100));

		assertThat(fields.errors()).as("errors").isEmpty();
		assertThat(fields.parameters()).as("parameters")
			.hasSize(100)
			.endsWith(new ExpectedParameter(ParameterPlace.BODY, "$.field100", ParameterType.TEXT, false));
	}

	@Test
	void examineNamesTheParametersWhenTheListHasMoreThan100() {
		assertThat(ParameterFields.examine(entries(101)).errors())
			.containsExactly(new FieldError(PARAMETERS, FieldProblem.WRONG_FORM));
	}

	private static List<Map<String, @Nullable Object>> entries(int number) {
		return IntStream.rangeClosed(1, number).mapToObj(i -> entry("body", "$.field" + i, "text")).toList();
	}

	private static Map<String, @Nullable Object> entry(String in, String path, String type) {
		return new HashMap<>(Map.of("in", in, "path", path, "type", type));
	}

}
