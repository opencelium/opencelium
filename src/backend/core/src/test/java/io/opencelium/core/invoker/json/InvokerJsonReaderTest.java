package io.opencelium.core.invoker.json;

import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.common.invoker.Invoker;
import io.opencelium.common.invoker.InvokerFormat;
import io.opencelium.core.invoker.CheckErrorCode;
import io.opencelium.core.invoker.CheckResult;
import io.opencelium.core.invoker.InvokerConfig;
import io.opencelium.core.invoker.check.InvokerCheckRun;
import io.opencelium.core.invoker.check.InvokerCheckService;
import io.opencelium.core.settings.SettingReader;
import io.opencelium.core.testsupport.fixture.InvokerFiles;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The JSON form of an invoker, read into the element tree of the invoker format, gets the check of an invoker file. The
 * JSON form of a valid file, as the read of an invoker gives it, has the model of the file, also when its fields are in
 * another order. The sample body of a request and of a response is not read, so a changed sample changes nothing.
 * <p>
 * A JSON form that breaks the structure or a rule of the format gets each error, and the element path of the error
 * gives the JSONPath of the part of the JSON form. The depth limit of the XML reader applies to the tree before the
 * structure: a JSON form with an element deeper than 64 levels gets only the error {@code too-deep}.
 */
class InvokerJsonReaderTest {

	private static final InvokerFormat FORMAT = InvokerFormat.version1();

	/** Reads each number as a decimal, so that the JSON form keeps each digit, as a JSON parser of core reads it. */
	private static final JsonMapper EXACT = JsonMapper.builder()
		.enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
		.build();

	private static final TypeReference<Map<String, Object>> JSON_OBJECT = new TypeReference<>() {
	};

	/** The deepest level of an element. The root element is at the level 1. */
	private static final int MAX_DEPTH = 64;

	/** The level of the first field of the body of a request: invoker, operations, operation, request, body, field. */
	private static final int FIRST_FIELD_LEVEL = 6;

	private InvokerCheckService check;

	@BeforeEach
	void checkWithTheDefaultLimit() {
		SettingReader settings = mock(SettingReader.class);
		when(settings.integer(InvokerConfig.MAX_SIZE_MB)).thenReturn(10);
		check = InvokerCheckRun.checkService(settings);
	}

	static Stream<Arguments> equalContentFiles() {
		return InvokerFiles.equalContentFiles().entrySet().stream()
			.map(file -> arguments(file.getKey(), file.getValue()));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("equalContentFiles")
	void readGivesATreeWithTheModelOfTheFileWhenTheJsonFormIsTheJsonFormOfAValidFile(String description,
			String file) {
		Invoker model = InvokerCheckRun.modelOf(file);

		CheckResult result = check.check(InvokerJsonReader.read(FORMAT, jsonFormOf(file)));

		assertValidWithTheModel(result, model, description);
	}

	@Test
	void readGivesATreeWithTheModelOfTheFileWhenTheFieldsOfTheJsonFormAreInAnotherOrder() {
		ObjectNode jsonForm = exampleJsonForm();
		ObjectNode reordered = EXACT.createObjectNode();
		List.of("operations", "test", "config", "name", "formatVersion")
			.forEach(field -> reordered.set(field, jsonForm.get(field)));
		ObjectNode operation = object(reordered, "/operations/0");
		ObjectNode request = (ObjectNode) operation.remove("request");
		operation.set("request", request);

		CheckResult result = check.check(InvokerJsonReader.read(FORMAT, mapOf(reordered)));

		assertValidWithTheModel(result, InvokerCheckRun.modelOf(InvokerFiles.example()), "the reordered JSON form");
	}

	@Test
	void readIgnoresTheSampleBodyOfARequestAndOfAResponseWhenTheSampleDiffersFromTheFields() {
		ObjectNode jsonForm = exampleJsonForm();
		object(jsonForm, "/operations/1/request").putObject("body").put("unknown", "sample");
		object(jsonForm, "/operations/0/responses/0").putArray("body").add(1).add(2);

		CheckResult result = check.check(InvokerJsonReader.read(FORMAT, mapOf(jsonForm)));

		assertValidWithTheModel(result, InvokerCheckRun.modelOf(InvokerFiles.example()), "the changed samples");
	}

	/**
	 * Each case changes the JSON form of the example file. An unknown field is an unknown element. A JSON value of
	 * another type than the format has at its place goes into the element tree as it is, and the structure check gives
	 * the error: a text or a number in an element without a text is a text of that element, each element of an array
	 * at the place of 1 element is 1 element, and each field of an object at the place of a text is a child element. A
	 * field with {@code null} is a missing field, and {@code null} in an array is an empty element.
	 */
	@ParameterizedTest(name = "{0}")
	@MethodSource("structureErrors")
	void readGivesATreeWhoseCheckNamesTheJsonPathOfTheErrorWhenTheJsonFormBreaksTheStructure(String description,
			Consumer<ObjectNode> change, String jsonPath, CheckErrorCode code) {
		ObjectNode jsonForm = exampleJsonForm();
		change.accept(jsonForm);

		List<Found> errors = errorsOf(jsonForm);

		assertThat(errors).as("the errors of %s", description).contains(new Found(jsonPath, code));
	}

	static Stream<Arguments> structureErrors() {
		return Stream.of(
				arguments("2 operations with the same ID",
						(Consumer<ObjectNode>) form -> object(form, "/operations/1").put("id", "getTicket"),
						"$.operations[1].id", CheckErrorCode.DUPLICATE_VALUE),
				arguments("an operation without a request",
						(Consumer<ObjectNode>) form -> object(form, "/operations/0").remove("request"),
						"$.operations[0].request", CheckErrorCode.MISSING_ELEMENT),
				arguments("an operation without an ID",
						(Consumer<ObjectNode>) form -> object(form, "/operations/1").remove("id"),
						"$.operations[1].id", CheckErrorCode.MISSING_ATTRIBUTE),
				arguments("a method outside the list",
						(Consumer<ObjectNode>) form -> object(form, "/operations/0/request").put("method", "FETCH"),
						"$.operations[0].request.method", CheckErrorCode.INVALID_VALUE),
				arguments("a name of 101 characters",
						(Consumer<ObjectNode>) form -> form.put("name", "x".repeat(101)), "$.name",
						CheckErrorCode.INVALID_VALUE),
				arguments("a text where a flag is a boolean",
						(Consumer<ObjectNode>) form -> object(form, "/config/0").put("required", "yes"),
						"$.config[0].required", CheckErrorCode.INVALID_VALUE),
				arguments("an unknown field of an operation",
						(Consumer<ObjectNode>) form -> object(form, "/operations/0").put("color", "red"),
						"$.operations[0].color", CheckErrorCode.UNKNOWN_ELEMENT),
				arguments("a text where the request is an object",
						(Consumer<ObjectNode>) form -> object(form, "/operations/0").put("request", "x"),
						"$.operations[0].request", CheckErrorCode.UNEXPECTED_TEXT),
				arguments("a number where the operations are an array",
						(Consumer<ObjectNode>) form -> form.put("operations", 5), "$.operations",
						CheckErrorCode.UNEXPECTED_TEXT),
				arguments("an array of 2 requests where the request is an object",
						(Consumer<ObjectNode>) form -> {
							ObjectNode operation = object(form, "/operations/0");
							JsonNode request = operation.get("request");
							operation.putArray("request").add(request.deepCopy()).add(request.deepCopy());
						}, "$.operations[0].request", CheckErrorCode.REPEATED_ELEMENT),
				arguments("an array of 2 texts where the name is a text",
						(Consumer<ObjectNode>) form -> form.putArray("name").add("a").add("b"), "$.name",
						CheckErrorCode.REPEATED_ELEMENT),
				arguments("an object where the name is a text",
						(Consumer<ObjectNode>) form -> form.putObject("name").put("a", 1), "$.name.a",
						CheckErrorCode.UNKNOWN_ELEMENT),
				arguments("null as the name",
						(Consumer<ObjectNode>) form -> form.putNull("name"), "$.name",
						CheckErrorCode.MISSING_ELEMENT),
				arguments("null as the first operation",
						(Consumer<ObjectNode>) form -> ((ArrayNode) form.get("operations")).set(0, form.nullNode()),
						"$.operations[0].id", CheckErrorCode.MISSING_ATTRIBUTE));
	}

	@Test
	void readGivesATreeWhoseCheckListsEachErrorWhenTheJsonFormHasTwoStructureErrors() {
		ObjectNode jsonForm = exampleJsonForm();
		object(jsonForm, "/operations/1").put("id", "getTicket");
		object(jsonForm, "/operations/0/request").put("method", "FETCH");

		List<Found> errors = errorsOf(jsonForm);

		assertThat(errors).as("the errors").contains(
				new Found("$.operations[0].request.method", CheckErrorCode.INVALID_VALUE),
				new Found("$.operations[1].id", CheckErrorCode.DUPLICATE_VALUE));
	}

	/**
	 * Each case changes the JSON form of an example file so that it breaks 1 rule of the format. Each rule set of the
	 * check has a case: the IDs and the items, the kinds of the items, the step references, the reference cycles, the
	 * authentication steps, the placeholders and the URLs, the parameters, the headers, the bodies, the fields, the
	 * responses, the error conditions, the test operation and the paginations.
	 */
	@ParameterizedTest(name = "{0}")
	@MethodSource("ruleErrors")
	void readGivesATreeWhoseCheckNamesTheJsonPathOfTheErrorWhenTheJsonFormBreaksARule(String description,
			String exampleJsonForm, Consumer<ObjectNode> change, String jsonPath, CheckErrorCode code) {
		ObjectNode jsonForm = (ObjectNode) EXACT.readTree(exampleJsonForm);
		change.accept(jsonForm);

		List<Found> errors = errorsOf(jsonForm);

		assertThat(errors).as("the errors of %s", description).contains(new Found(jsonPath, code));
	}

	static Stream<Arguments> ruleErrors() {
		return Stream.of(
				arguments("a header Content-Type in a request", InvokerFiles.exampleJsonForm(),
						(Consumer<ObjectNode>) form -> ((ArrayNode) form.at("/operations/0/request/headers"))
							.addObject().put("name", "Content-Type").put("value", "application/json"),
						"$.operations[0].request.headers[1]", CheckErrorCode.CONTENT_TYPE_HEADER_NOT_ALLOWED),
				arguments("a query in a URL", InvokerFiles.exampleJsonForm(),
						(Consumer<ObjectNode>) form -> object(form, "/operations/1/request").put("url",
								"{url}/tickets?draft=true"),
						"$.operations[1].request.url", CheckErrorCode.QUERY_IN_URL),
				arguments("a test operation that is no operation", InvokerFiles.exampleJsonForm(),
						(Consumer<ObjectNode>) form -> form.put("test", "listTickets"), "$.test",
						CheckErrorCode.UNKNOWN_TEST_OPERATION),
				arguments("a default value of a protected item", InvokerFiles.exampleJsonForm(),
						(Consumer<ObjectNode>) form -> object(form, "/config/1").put("value", "default"),
						"$.config[1]", CheckErrorCode.ITEM_VALUE_NOT_ALLOWED),
				arguments("an error condition with 2 operators", InvokerFiles.exampleJsonForm(),
						(Consumer<ObjectNode>) form -> object(form, "/operations/0/responses/0/errorIfs/1")
							.put("exists", true),
						"$.operations[0].responses[0].errorIfs[1]", CheckErrorCode.INVALID_ERROR_CONDITION),
				arguments("a pagination target that is no parameter", InvokerFiles.paginationExampleJsonForm(),
						(Consumer<ObjectNode>) form -> object(form, "/operations/0/pagination").put("param",
								"cursorAt"),
						"$.operations[0].pagination.param", CheckErrorCode.UNKNOWN_TARGET),
				arguments("a header Content-Type in an authentication step",
						InvokerFiles.authenticationExampleJsonForm(),
						(Consumer<ObjectNode>) form -> object(form, "/authentication/1/request/headers/0").put("name",
								"Content-Type"),
						"$.authentication[1].request.headers[0]", CheckErrorCode.CONTENT_TYPE_HEADER_NOT_ALLOWED),
				arguments("an operation ID that starts with a digit", InvokerFiles.exampleJsonForm(),
						(Consumer<ObjectNode>) form -> object(form, "/operations/1").put("id", "1createTicket"),
						"$.operations[1].id", CheckErrorCode.INVALID_ID),
				arguments("a lifetime of a public item", InvokerFiles.exampleJsonForm(),
						(Consumer<ObjectNode>) form -> object(form, "/config/0").put("lifetime", 60),
						"$.config[0].lifetime", CheckErrorCode.LIFETIME_NOT_ALLOWED),
				arguments("a step reference to an unknown step", InvokerFiles.authenticationExampleJsonForm(),
						(Consumer<ObjectNode>) form -> object(form, "/config/3").put("value",
								"{#method-C.body.$.sessionID}"),
						"$.config[3]", CheckErrorCode.UNKNOWN_STEP),
				arguments("a step whose request needs the item of its own step reference",
						InvokerFiles.authenticationExampleJsonForm(),
						(Consumer<ObjectNode>) form -> object(form, "/authentication/0/request/schema/fields/0")
							.put("value", "{sessionID}"),
						"$.config[3]", CheckErrorCode.REFERENCE_CYCLE),
				arguments("an authentication step with the ID of an operation",
						InvokerFiles.authenticationExampleJsonForm(),
						(Consumer<ObjectNode>) form -> object(form, "/authentication/1").put("id", "getUsers"),
						"$.authentication[1].id", CheckErrorCode.STEP_ID_IN_USE),
				arguments("a path parameter that is not required", InvokerFiles.exampleJsonForm(),
						(Consumer<ObjectNode>) form -> object(form, "/operations/0/request/params/0").put("required",
								false),
						"$.operations[0].request.params[0].required", CheckErrorCode.PATH_PARAMETER_NOT_REQUIRED),
				arguments("the flag graphql of a form body", InvokerFiles.authenticationExampleJsonForm(),
						(Consumer<ObjectNode>) form -> object(form, "/authentication/0/request/schema").put("graphql",
								true),
						"$.authentication[0].request.schema.graphql", CheckErrorCode.GRAPHQL_NOT_ALLOWED),
				arguments("child fields of a text field", InvokerFiles.exampleJsonForm(),
						(Consumer<ObjectNode>) form -> object(form, "/operations/1/request/schema/fields/0")
							.putArray("fields").addObject().put("name", "first"),
						"$.operations[1].request.schema.fields[0]", CheckErrorCode.FIELDS_NOT_ALLOWED),
				arguments("a status outside 100 to 599", InvokerFiles.exampleJsonForm(),
						(Consumer<ObjectNode>) form -> object(form, "/operations/1/responses/0").put("status", "601"),
						"$.operations[1].responses[0].status", CheckErrorCode.INVALID_STATUS));
	}

	@Test
	void readGivesAValidTreeWhenTheDeepestFieldIsAtTheDepthLimit() {
		ObjectNode jsonForm = exampleJsonForm();
		ArrayNode fields = (ArrayNode) jsonForm.at("/operations/1/request/schema/fields");
		fields.set(1, nestedFields(MAX_DEPTH - FIRST_FIELD_LEVEL + 1));

		CheckResult result = check.check(InvokerJsonReader.read(FORMAT, mapOf(jsonForm)));

		assertThat(result.errors()).as("the errors of a field at the level %d", MAX_DEPTH).isEmpty();
	}

	/** The name of 101 characters breaks the structure too, but the depth comes first and stops the check. */
	@Test
	void readGivesATreeWhoseCheckHasOnlyTheErrorTooDeepWhenAFieldIsDeeperThanTheDepthLimit() {
		ObjectNode jsonForm = exampleJsonForm();
		jsonForm.put("name", "x".repeat(101));
		int fieldsToTheLimit = MAX_DEPTH - FIRST_FIELD_LEVEL + 1;
		ArrayNode fields = (ArrayNode) jsonForm.at("/operations/1/request/schema/fields");
		fields.set(1, nestedFields(fieldsToTheLimit + 1));

		List<Found> errors = errorsOf(jsonForm);

		String firstTooDeep = "$.operations[1].request.schema.fields[1]" + ".fields[0]".repeat(fieldsToTheLimit);
		assertThat(errors).as("the errors of a field at the level %d", MAX_DEPTH + 1)
			.containsExactly(new Found(firstTooDeep, CheckErrorCode.TOO_DEEP));
	}

	private void assertValidWithTheModel(CheckResult result, Invoker model, String description) {
		assertThat(result.errors()).as("the errors of %s", description).isEmpty();
		assertThat(InvokerJsonForm.of(result.invoker())).as("the model of %s", description)
			.isEqualTo(InvokerJsonForm.of(model));
	}

	/**
	 * The errors of the check of the tree of the JSON form, each with its JSONPath. An error about the whole invoker
	 * has no element path, and it keeps no JSONPath.
	 */
	private List<Found> errorsOf(ObjectNode jsonForm) {
		return check.check(InvokerJsonReader.read(FORMAT, mapOf(jsonForm))).errors().stream()
			.map(error -> new Found(error.path() == null ? null : JsonPaths.of(FORMAT, error.path()), error.code()))
			.toList();
	}

	/** The JSON form of the valid file, as the read of the invoker gives it. */
	private static Map<String, Object> jsonFormOf(String file) {
		return EXACT.readValue(InvokerCheckRun.invokerOf(file).toString(), JSON_OBJECT);
	}

	private static Map<String, Object> mapOf(ObjectNode jsonForm) {
		return EXACT.readValue(jsonForm.toString(), JSON_OBJECT);
	}

	private static ObjectNode exampleJsonForm() {
		return (ObjectNode) EXACT.readTree(InvokerFiles.exampleJsonForm());
	}

	private static ObjectNode object(JsonNode root, String pointer) {
		return (ObjectNode) root.at(pointer);
	}

	/**
	 * @param count the number of fields, each in the one before it, at least 1
	 * @return the outer field: each field is an object with 1 child field, and the innermost field is a text
	 */
	private static ObjectNode nestedFields(int count) {
		ObjectNode innermost = EXACT.createObjectNode().put("name", "f").put("type", "string");
		ObjectNode field = innermost;
		for (int i = 1; i < count; i++) {
			ObjectNode parent = EXACT.createObjectNode().put("name", "f").put("type", "object");
			parent.putArray("fields").add(field);
			field = parent;
		}
		return field;
	}

	/**
	 * An error of the check result with its JSONPath.
	 *
	 * @param path the JSONPath of the error
	 * @param code the error code
	 */
	private record Found(String path, CheckErrorCode code) {

	}

}
