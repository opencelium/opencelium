package io.opencelium.core.invoker.edit;

import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.core.invoker.model.JsonObjectBody;
import io.opencelium.core.testsupport.fixture.InvokerFiles;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The merge of the body of a change of a part into the JSON form of the stored invoker.
 * <p>
 * The JSON form of 1 operation replaces only the operation with the operation ID of the path, at its place; each other
 * part stays. A body with another operation ID is no merge, because a change of 1 operation keeps the ID. A body without
 * an operation ID, or with {@code null} for it, gives no other ID: it is merged, and the check names the missing ID. An
 * operation ID that no operation has, also the ID of an authentication step, is an unknown operation ID.
 * <p>
 * A {@code PATCH} body changes only its parts: the name, the description, the hint, the license text and the tags.
 * The tags of the body replace all the tags, and {@code null} removes an optional part. {@code null} for the name and
 * any other field, also with a part next to it, is no merge.
 */
class JsonFormMergeTest {

	/** Reads each number as a decimal, as the reader of a JSON object body does. */
	private static final JsonMapper EXACT = JsonMapper.builder()
		.enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
		.build();

	private static final TypeReference<Map<String, Object>> JSON_OBJECT = new TypeReference<>() {
	};

	@Test
	void patchGivesTheFormWithTheNewNameHintAndTagsWhenTheBodyHasThem() {
		ObjectNode expected = eachPartJsonForm();
		expected.put("name", "Help Desk").put("hint", "Ask the owner.");
		expected.putArray("tags").add("crm");

		Optional<JsonObjectBody> merged = JsonFormMerge.patch(mapOf(eachPartJsonForm()),
				mapOf("{\"name\": \"Help Desk\", \"hint\": \"Ask the owner.\", \"tags\": [\"crm\"]}"));

		assertThat(merged.map(JsonObjectBody::fields)).as("the merged JSON form").contains(mapOf(expected));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "description", "hint", "license", "tags" })
	void patchGivesTheFormWithoutThePartWhenTheBodyGivesNullForAnOptionalPart(String part) {
		ObjectNode expected = eachPartJsonForm();
		assertThat(expected.has(part)).as("the part %s before the change", part).isTrue();
		expected.remove(part);

		Optional<JsonObjectBody> merged = JsonFormMerge.patch(mapOf(eachPartJsonForm()),
				mapOf("{\"" + part + "\": null}"));

		assertThat(merged.map(JsonObjectBody::fields)).as("the merged JSON form").contains(mapOf(expected));
	}

	@Test
	void patchGivesTheFormWithTheNewPartsWhenTheInvokerHasNoneOfThem() {
		ObjectNode expected = exampleJsonForm();
		expected.put("description", "The tickets of the help desk.").put("hint", "Ask the owner.").put("license", "MIT");
		expected.putArray("tags").add("crm").add("tickets");

		Optional<JsonObjectBody> merged = JsonFormMerge.patch(mapOf(exampleJsonForm()),
				mapOf("{\"description\": \"The tickets of the help desk.\", \"hint\": \"Ask the owner.\","
						+ " \"license\": \"MIT\", \"tags\": [\"crm\", \"tickets\"]}"));

		assertThat(merged.map(JsonObjectBody::fields)).as("the merged JSON form").contains(mapOf(expected));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "{\"name\": null}", "{\"name\": null, \"hint\": \"Ask the owner.\"}" })
	void patchGivesNothingWhenTheBodyGivesNullForTheName(String body) {
		Optional<JsonObjectBody> merged = JsonFormMerge.patch(mapOf(eachPartJsonForm()), mapOf(body));

		assertThat(merged).as("the merged JSON form").isEmpty();
	}

	/**
	 * The config items and the authentication apply to many operations, and an operation changes only by its own
	 * endpoint, so a {@code PATCH} body cannot name them, also not with {@code null}. The fields of the read that a
	 * change does not use, and a field that the format does not have, are other fields too.
	 */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "{\"operations\": []}", "{\"config\": []}", "{\"authentication\": null}",
			"{\"test\": \"listTickets\"}", "{\"formatVersion\": 1}", "{\"key\": \"6f1c2a\"}", "{\"color\": \"blue\"}",
			"{\"hint\": \"Ask the owner.\", \"operations\": []}" })
	void patchGivesNothingWhenTheBodyHasAnotherField(String body) {
		Optional<JsonObjectBody> merged = JsonFormMerge.patch(mapOf(eachPartJsonForm()), mapOf(body));

		assertThat(merged).as("the merged JSON form").isEmpty();
	}

	/** The first operation, the config items, the test operation and each other part stay as they are. */
	@Test
	void replaceOperationGivesTheFormWithTheBodyAtThePlaceOfTheOperationWhenTheBodyHasTheIdOfThePath() {
		ObjectNode operation = operation(exampleJsonForm(), 1);
		operation.put("name", "Open a ticket");
		ObjectNode expected = exampleJsonForm();
		((ArrayNode) expected.get("operations")).set(1, operation);

		OperationMerge merge = JsonFormMerge.replaceOperation(mapOf(exampleJsonForm()), "createTicket",
				mapOf(operation));

		assertThat(merge).as("the merge").isInstanceOfSatisfying(OperationMerge.Merged.class, merged -> assertThat(
				merged.jsonForm().fields()).as("the merged JSON form").isEqualTo(mapOf(expected)));
	}

	static Stream<Arguments> operationsWithoutAnId() {
		ObjectNode withoutTheField = operation(exampleJsonForm(), 1);
		withoutTheField.remove("id");
		ObjectNode withNull = operation(exampleJsonForm(), 1);
		withNull.putNull("id");
		return Stream.of(arguments("no field id", withoutTheField), arguments("the id null", withNull));
	}

	/**
	 * A body without an operation ID gives no other ID, so the merge keeps the body as it is, and the check of the
	 * result names the missing ID.
	 */
	@ParameterizedTest(name = "{0}")
	@MethodSource("operationsWithoutAnId")
	void replaceOperationGivesTheFormWithTheBodyAtThePlaceOfTheOperationWhenTheBodyHasNoId(String description,
			ObjectNode operation) {
		ObjectNode expected = exampleJsonForm();
		((ArrayNode) expected.get("operations")).set(1, operation.deepCopy());

		OperationMerge merge = JsonFormMerge.replaceOperation(mapOf(exampleJsonForm()), "createTicket",
				mapOf(operation));

		assertThat(merge).as("the merge of a body with %s", description).isInstanceOfSatisfying(
				OperationMerge.Merged.class, merged -> assertThat(merged.jsonForm().fields())
					.as("the merged JSON form").isEqualTo(mapOf(expected)));
	}

	/** The ID of another operation of the invoker and a new ID both change the ID of the operation of the path. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "getTicket", "closeTicket" })
	void replaceOperationGivesOtherIdWhenTheBodyHasAnotherOperationId(String id) {
		ObjectNode operation = operation(exampleJsonForm(), 1);
		operation.put("id", id);

		OperationMerge merge = JsonFormMerge.replaceOperation(mapOf(exampleJsonForm()), "createTicket",
				mapOf(operation));

		assertThat(merge).as("the merge").isEqualTo(new OperationMerge.OtherId());
	}

	@Test
	void replaceOperationGivesUnknownIdWhenNoOperationHasTheIdOfThePath() {
		ObjectNode operation = operation(exampleJsonForm(), 1);
		operation.put("id", "closeTicket");

		OperationMerge merge = JsonFormMerge.replaceOperation(mapOf(exampleJsonForm()), "closeTicket",
				mapOf(operation));

		assertThat(merge).as("the merge").isEqualTo(new OperationMerge.UnknownId());
	}

	/** The authentication step {@code login} is an item of the array {@code authentication}, not of {@code operations}. */
	@Test
	void replaceOperationGivesUnknownIdWhenTheIdIsTheIdOfAnAuthenticationStep() {
		ObjectNode step = (ObjectNode) eachPartJsonForm().at("/authentication/0").deepCopy();
		assertThat(step.get("id").asString()).as("the ID of the authentication step").isEqualTo("login");
		step.put("name", "Log in again");

		OperationMerge merge = JsonFormMerge.replaceOperation(mapOf(eachPartJsonForm()), "login", mapOf(step));

		assertThat(merge).as("the merge").isEqualTo(new OperationMerge.UnknownId());
	}

	/** The JSON form of the example file: 2 operations, and no description, hint, license text or tags. */
	private static ObjectNode exampleJsonForm() {
		return (ObjectNode) EXACT.readTree(InvokerFiles.exampleJsonForm());
	}

	/** The JSON form of the file with each part: a description, a hint, a license text, 2 tags and 1 step. */
	private static ObjectNode eachPartJsonForm() {
		return (ObjectNode) EXACT.readTree(InvokerFiles.eachPartJsonForm(""));
	}

	/** A copy of the operation at the index of the array {@code operations}. */
	private static ObjectNode operation(JsonNode jsonForm, int index) {
		return (ObjectNode) jsonForm.get("operations").get(index).deepCopy();
	}

	private static Map<String, Object> mapOf(JsonNode json) {
		return mapOf(json.toString());
	}

	/** The fields of the JSON object as a JSON parser of core gives them, with each number as its exact decimal. */
	private static Map<String, Object> mapOf(String json) {
		return EXACT.readValue(json, JSON_OBJECT);
	}

}
