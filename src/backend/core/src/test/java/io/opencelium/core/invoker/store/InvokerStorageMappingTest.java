package io.opencelium.core.invoker.store;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import io.opencelium.common.invoker.Body;
import io.opencelium.common.invoker.ConfigItem;
import io.opencelium.common.invoker.ErrorCondition;
import io.opencelium.common.invoker.Field;
import io.opencelium.common.invoker.Header;
import io.opencelium.common.invoker.Invoker;
import io.opencelium.common.invoker.Items;
import io.opencelium.common.invoker.Operation;
import io.opencelium.common.invoker.Parameter;
import io.opencelium.common.invoker.Request;
import io.opencelium.common.invoker.Response;
import io.opencelium.core.testsupport.fixture.InvokerFiles;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The storage mapping writes an invoker model as a document and reads the model back from it. A model, its document as
 * the database gives it back, and the model of that document are equal: each part of a valid file, each digit and the
 * scale of a decimal, a placeholder in place of a typed default value, a flag with the value {@code false} apart from a
 * flag that the model does not have, and an empty list apart from a list that the model does not have. A default value
 * is kept as its text, also a decimal of 1,000 digits: a BSON decimal holds only 34 digits. The document holds only
 * texts, whole numbers, flags, lists and documents, and no Java class name, so that a rename of a class of the model
 * does not break a stored invoker.
 */
class InvokerStorageMappingTest {

	/** A whole number of 1,000 digits, the longest text of a number that an invoker file can give. */
	private static final String THOUSAND_DIGITS = "1234567890".repeat(100);

	/** The field of the Java class that the object mapping of Spring Data writes into a document. */
	private static final String CLASS_FIELD = "_class";

	static Stream<Arguments> validFiles() {
		return Stream.of(arguments("the example file", InvokerFiles.example()),
				arguments("the file with each part", InvokerFiles.eachPart("")),
				arguments("the example file of the authentication", InvokerFiles.authenticationExample()),
				arguments("the example file of the paging", InvokerFiles.paginationExample()),
				arguments("the file with refusal rules", InvokerFiles.refusalRules()));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("validFiles")
	void toInvokerGivesTheModelOfTheFileWhenTheDocumentIsTheStoredDocumentOfThatModel(String description,
			String file) {
		Invoker model = InvokerModels.of(file);

		assertThat(roundTrip(model)).isEqualTo(model);
	}

	@Test
	void toInvokerGivesTheModelWhenTheModelHasEachElementAndEachAttributeOfTheFormat() {
		Invoker model = InvokerModels.withEachPart();

		assertThat(roundTrip(model)).isEqualTo(model);
	}

	@Test
	void toInvokerGivesEachDigitAndTheScaleOfEachDecimalWhenTheDefaultValuesHave1000DigitsZerosAtTheEndAndAnExponent() {
		Invoker model = withParameters(
				parameter("big", "integer", null, new BigDecimal(THOUSAND_DIGITS)),
				parameter("negative", "integer", "int64", new BigDecimal("-9223372036854775808")),
				parameter("ratio", "number", "double", new BigDecimal("0.50")),
				parameter("thousand", "number", null, new BigDecimal("1E+3")),
				parameter("tiny", "number", null, new BigDecimal("-0." + "0".repeat(40) + "1")),
				parameter("long", "number", null, new BigDecimal("9".repeat(500) + "." + "1".repeat(499))));

		Invoker read = roundTrip(model);

		assertThat(read).isEqualTo(model);
		assertThat(read.operations().get(0).request().params()).extracting(Parameter::value)
			.allSatisfy(value -> assertThat(value).isInstanceOf(BigDecimal.class));
	}

	/**
	 * A decimal with a positive exponent has a text of at most 1,000 characters in the file, but the scientific text of
	 * the JDK puts a point and a longer exponent into it. The stored text must stay readable for each such value.
	 */
	@Test
	void toInvokerGivesTheDecimalWhenALongDecimalHasAPositiveExponentAndItsTextInTheFileIsNear1000Characters() {
		Invoker model = withParameters(
				parameter("wide", "number", null, new BigDecimal("9".repeat(995) + "e1")),
				parameter("wider", "number", null, new BigDecimal("9".repeat(998) + "e1")),
				parameter("negative", "number", null, new BigDecimal("-" + "9".repeat(994) + "e1")));

		Invoker read = roundTrip(model);

		assertThat(read).isEqualTo(model);
	}

	@Test
	void toInvokerGivesThePlaceholderAsATextWhenATypedDefaultValueIsOnePlaceholder() {
		Invoker model = withParameters(parameter("limit", "integer", "int32", "{limit}"),
				parameter("ratio", "number", null, "{ratio}"), parameter("open", "boolean", null, "{open}"),
				parameter("code", "string", null, "007"), parameter("free", null, null, "{limit} items"));

		Invoker read = roundTrip(model);

		assertThat(read).isEqualTo(model);
		assertThat(read.operations().get(0).request().params()).extracting(Parameter::value)
			.allSatisfy(value -> assertThat(value).isInstanceOf(String.class));
	}

	@Test
	void toDocumentKeepsADefaultValueOf1000DigitsAsItsTextWhenTheTypeIsInteger() {
		Invoker model = withParameters(parameter("big", "integer", null, new BigDecimal(THOUSAND_DIGITS)));

		Document stored = InvokerModels.throughBson(InvokerStorageMapping.toDocument(model));

		Document request = stored.getList("operations", Document.class).get(0).get("request", Document.class);
		Object value = request.getList("params", Document.class).get(0).get("value");
		assertThat(value).as("the default value in the document").isEqualTo(THOUSAND_DIGITS);
	}

	@Test
	void toInvokerGivesFalseAndAnAbsentFlagApartWhenAFlagIsFalseInOnePartAndAbsentInTheSamePartBeside() {
		Field falseField = new Field("internal", null, "boolean", null, false, false, null, null, false);
		Field absentField = new Field("note", null, "boolean", null, null, null, null, null, null);
		Items falseItems = new Items("string", null, false, null, null);
		Items absentItems = new Items("string", null, null, null, null);
		Parameter falseParameter = new Parameter("ids", "query", "array", null, false, "form", false, falseItems,
				null);
		Parameter absentParameter = new Parameter("tags", "query", "array", null, null, null, null, absentItems,
				null);
		Request request = new Request("POST", "{url}/notes", List.of(falseParameter, absentParameter),
				List.of(new Header("X-Trace", false, null), new Header("X-Span", null, null)),
				new Body("application/json", "object", false, List.of(falseField, absentField), null));
		Response falseResponse = new Response("200", null,
				new Body("application/json", null, null, null, null),
				List.of(new ErrorCondition("body.$.error", false, null, null),
						new ErrorCondition("body.$.fault", null, null, null)));
		Operation operation = new Operation("addNote", "Add a note", null, request, null, List.of(falseResponse));
		Invoker model = new Invoker(1, "Flag Desk", null, null, null, null,
				List.of(new ConfigItem("url", "public", false, null, null, null),
						new ConfigItem("apiKey", "protected", null, null, null, null)),
				null, null, null, List.of(operation));

		assertThat(roundTrip(model)).isEqualTo(model);
	}

	@Test
	void toInvokerGivesAnEmptyListAndAnAbsentListApartWhenOnePartHasAnEmptyListAndAnotherHasNone() {
		Response emptyErrorConditions = new Response("200", null, null, List.of());
		Response emptyHeaders = new Response("201", List.of(), new Body("application/json", null, null, List.of(),
				new Items("object", null, null, List.of(), null)), null);
		Request request = new Request("GET", "{url}/tickets", List.of(), null, null);
		Operation operation = new Operation("listTickets", "List the tickets", null, request, null,
				List.of(emptyErrorConditions, emptyHeaders));
		Invoker model = new Invoker(1, "List Desk", null, null, null, List.of(), List.of(), null, null, null,
				List.of(operation));
		Invoker withoutOperations = new Invoker(1, "Empty Desk", null, null, null, null, List.of(), List.of(), null,
				null, List.of());

		assertThat(roundTrip(model)).as("the model with empty lists").isEqualTo(model);
		assertThat(roundTrip(withoutOperations)).as("the model without operations").isEqualTo(withoutOperations);
	}

	@Test
	void toDocumentHoldsOnlyTextsWholeNumbersFlagsListsAndDocumentsWhenTheModelHasEachPart() {
		Document document = InvokerStorageMapping.toDocument(InvokerModels.withEachPart());

		List<String> others = new ArrayList<>();
		collectOtherValues("", document, others);
		assertThat(others).as("the values that are not a text, a whole number, a flag, a list or a document")
			.isEmpty();
	}

	/** Core stored such a document before the format had refusal rules. */
	@Test
	void toInvokerGivesNoRefusalRulesWhenTheDocumentHasNoneOfThem() {
		Document stored = InvokerModels
			.throughBson(InvokerStorageMapping.toDocument(InvokerModels.of(InvokerFiles.refusalRules())));
		assertThat(stored.getList("tooManyRequests", Document.class)).as("the stored refusal rules")
			.containsExactly(new Document("status", "403").append("contains", "rateLimitExceeded"),
					new Document("status", "503"),
					new Document("status", "200").append("contains", "THROTTLED"),
					new Document("status", "403").append("contains", "\"quota\" < 1 & closed"));

		stored.remove("tooManyRequests");
		Invoker read = InvokerStorageMapping.toInvoker(stored);

		assertThat(read.tooManyRequests()).as("the refusal rules").isNull();
		assertThat(read.name()).isEqualTo("Refusal Desk");
	}

	/** The model of the document of the model, as the database gives the document back. */
	private static Invoker roundTrip(Invoker model) {
		return InvokerStorageMapping.toInvoker(InvokerModels.throughBson(InvokerStorageMapping.toDocument(model)));
	}

	/** A model with 1 operation whose request has the parameters, in the query. */
	private static Invoker withParameters(Parameter... parameters) {
		Request request = new Request("GET", "{url}/tickets", List.of(parameters), null, null);
		Operation operation = new Operation("listTickets", "List the tickets", null, request, null,
				List.of(new Response("200", null, null, null)));
		return new Invoker(1, "Value Desk", null, null, null, null,
				List.of(new ConfigItem("url", "public", true, null, null, "https://desk.example.com")), null,
				null, "listTickets", List.of(operation));
	}

	private static Parameter parameter(String name, String type, String format, Object value) {
		return new Parameter(name, "query", type, format, null, null, null, null, value);
	}

	/**
	 * Each value of the tree that is not a text, a whole number, a flag, a list, a document or null, and each field
	 * {@value #CLASS_FIELD}, with its place in the tree.
	 */
	private static void collectOtherValues(String place, Object value, List<String> others) {
		if (value instanceof Map<?, ?> document) {
			for (Map.Entry<?, ?> field : document.entrySet()) {
				String fieldPlace = place + "/" + field.getKey();
				if (CLASS_FIELD.equals(field.getKey())) {
					others.add(fieldPlace + ": a Java class name");
				}
				collectOtherValues(fieldPlace, field.getValue(), others);
			}
		}
		else if (value instanceof List<?> list) {
			for (int i = 0; i < list.size(); i++) {
				collectOtherValues(place + "[" + i + "]", list.get(i), others);
			}
		}
		else if (value != null && !(value instanceof String || value instanceof Integer || value instanceof Long
				|| value instanceof Boolean)) {
			others.add(place + ": " + value.getClass().getName());
		}
	}

}
