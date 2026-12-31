package io.opencelium.core.workflow.rules;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.assertj.core.groups.Tuple;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.core.workflow.shared.WorkflowBody;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

class PlaceConnectorsTest {

	private static final Set<String> USABLE_KEYS = Set.of("6f1c2a", "8b20d4");

	private static final UnaryOperator<Set<String>> USABLE = keys -> keys.stream()
		.filter(USABLE_KEYS::contains)
		.collect(Collectors.toSet());

	private static final Set<String> PLACES = Set.of("ticketSystem", "connector_1");

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "{ \"ticketSystem\": \"6f1c2a\", \"connector_1\": \"8b20d4\" }",
			"{ \"ticketSystem\": \"6f1c2a\", \"connector_1\": \"6f1c2a\" }" })
	void examineGivesNoErrorWhenEachPlaceHasAUsableConnector(String connectors) {
		assertThat(errorsOf(connectors)).isEmpty();
	}

	@Test
	void examineGivesNoErrorWhenTheWorkflowTemplateHasNoPlaceAndTheBodyNamesNone() {
		CheckResult result = PlaceConnectors.examine(bodyWith("{}"), Set.of(), USABLE);

		assertThat(result.errors()).isEmpty();
	}

	@Test
	void examineNamesOnlyThePlaceWithoutAConnectorWhenTheOtherPlaceHasOne() {
		assertThat(errorsOf("{ \"ticketSystem\": \"6f1c2a\" }"))
			.containsExactly(tuple("/connectors/connector_1", "place-without-connector"));
	}

	@Test
	void examineNamesEachPlaceWhenNoPlaceHasAConnector() {
		assertThat(errorsOf("{}")).containsExactlyInAnyOrder(
				tuple("/connectors/ticketSystem", "place-without-connector"),
				tuple("/connectors/connector_1", "place-without-connector"));
	}

	@Test
	void examineNamesEachPlaceWhenTheBodyHasNoFieldConnectors() {
		CheckResult result = PlaceConnectors.examine(body("{ \"name\": \"Tickets Berlin\" }"), PLACES, USABLE);

		assertThat(result.errors()).extracting(Finding::path, error -> error.code().code())
			.containsExactlyInAnyOrder(tuple("/connectors/ticketSystem", "place-without-connector"),
					tuple("/connectors/connector_1", "place-without-connector"));
	}

	@Test
	void examineGivesNoErrorWhenTheWorkflowTemplateHasNoPlaceAndTheBodyHasNoFieldConnectors() {
		CheckResult result = PlaceConnectors.examine(body("{ \"name\": \"Tickets Berlin\" }"), Set.of(), USABLE);

		assertThat(result.errors()).isEmpty();
	}

	/// The path is a JSON Pointer, which has `~1` for `/` and `~0` for `~`.
	@Test
	void examineNamesTheUnknownPlaceWhenTheWorkflowTemplateDoesNotHaveThePlace() {
		assertThat(errorsOf("""
				{ "ticketSystem": "6f1c2a", "connector_1": "8b20d4", "connector_2": "6f1c2a", "a/b~c": "6f1c2a" }
				""")).containsExactlyInAnyOrder(tuple("/connectors/connector_2", "unknown-place"),
				tuple("/connectors/a~1b~0c", "unknown-place"));
	}

	@Test
	void examineGives1ErrorForEachPlaceWhen2PlacesHaveTheSameConnectorThatIsNotUsable() {
		assertThat(errorsOf("{ \"ticketSystem\": \"9b3e07\", \"connector_1\": \"9b3e07\" }"))
			.containsExactlyInAnyOrder(tuple("/connectors/ticketSystem", "connector-not-usable"),
					tuple("/connectors/connector_1", "connector-not-usable"));
	}

	@Test
	void examineGivesAllErrorsTogetherWhenEachPlaceHasAnotherError() {
		assertThat(errorsOf("{ \"ticketSystem\": \"9b3e07\", \"connector_2\": \"6f1c2a\" }"))
			.containsExactlyInAnyOrder(tuple("/connectors/ticketSystem", "connector-not-usable"),
					tuple("/connectors/connector_1", "place-without-connector"),
					tuple("/connectors/connector_2", "unknown-place"));
	}

	@Test
	void examineGivesOnlyWrongTypeForThePlaceWhenItsConnectorKeyIsANumber() {
		assertThat(errorsOf("{ \"ticketSystem\": 5, \"connector_1\": \"8b20d4\" }"))
			.containsExactly(tuple("/connectors/ticketSystem", "wrong-type"));
	}

	@Test
	void examineGivesOnlyWrongTypeForTheFieldWhenConnectorsIsAList() {
		assertThat(errorsOf("[ \"a\" ]")).containsExactly(tuple("/connectors", "wrong-type"));
	}

	/// The JSON escape is the only form of half of a surrogate pair in a body.
	@Test
	void examineGivesOnlyInvalidValueForThePlaceWhenItsConnectorKeyHasHalfOfASurrogatePair() {
		assertThat(errorsOf("{ \"ticketSystem\": \"6f1c2a\\ud800\", \"connector_1\": \"8b20d4\" }"))
			.containsExactly(tuple("/connectors/ticketSystem", "invalid-value"));
	}

	@Test
	void examineGivesNoErrorOfAnotherFieldWhenTheNameAndAPlaceAreIncorrect() {
		CheckResult result = PlaceConnectors.examine(body("""
				{ "name": "", "colour": "red", "connectors": { "ticketSystem": "6f1c2a" } }
				"""), PLACES, USABLE);

		assertThat(result.errors()).extracting(Finding::path, error -> error.code().code())
			.containsExactly(tuple("/connectors/connector_1", "place-without-connector"));
	}

	/// A body of a few MB can name many thousands of places.
	@Test
	void examineGives100ErrorsWhenTheBodyNames101UnknownPlaces() {
		String connectors = IntStream.rangeClosed(1, 101)
			.mapToObj(number -> "\"place_" + number + "\": \"6f1c2a\"")
			.collect(Collectors.joining(", ", "{ ", " }"));

		CheckResult result = PlaceConnectors.examine(bodyWith(connectors), Set.of(), USABLE);

		assertThat(result.errors()).hasSize(100).allMatch(error -> error.code().code().equals("unknown-place"));
	}

	private static List<Tuple> errorsOf(String connectors) {
		return PlaceConnectors.examine(bodyWith(connectors), PLACES, USABLE)
			.errors()
			.stream()
			.map(error -> tuple(error.path(), error.code().code()))
			.toList();
	}

	private static WorkflowBody bodyWith(String connectors) {
		return body("{ \"name\": \"Tickets Berlin\", \"connectors\": " + connectors + " }");
	}

	private static WorkflowBody body(String json) {
		return WorkflowBody.parse(json.getBytes(StandardCharsets.UTF_8)).orElseThrow();
	}

}
