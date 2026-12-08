package io.opencelium.core.invoker;

import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import io.opencelium.core.invoker.InvokerCheckRun.Found;
import io.opencelium.core.testsupport.fixture.InvokerFiles;

import static io.opencelium.core.invoker.InvokerCheckRun.changed;
import static io.opencelium.core.invoker.InvokerCheckRun.errorsOf;
import static io.opencelium.core.invoker.InvokerCheckRun.example;
import static io.opencelium.core.invoker.InvokerCheckRun.withRequestBody;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The check names an incorrect test operation with its line number, its element path and its error code. The attribute
 * {@code test} of the operations names the test operation, which a connector test executes without input:
 * <ul>
 * <li>The attribute names the ID of an operation of the file, in the same case. An empty attribute names no operation.
 * The error is at the attribute, and an unknown test operation has no other error of the test operation. A file
 * without the attribute has no test operation.</li>
 * <li>Each required parameter, header and field of the request of the test operation has a default value. A path
 * parameter is always required, and a query parameter only with {@code required="true"}. A header and a field are
 * required with {@code required="true"}. A required object or array field gets its value from its child fields, so only
 * its child fields are examined, at each depth. A field that can be null needs a default value too, and a placeholder
 * is a default value.</li>
 * <li>The responses of the test operation and the requests of the other operations are not examined.</li>
 * </ul>
 * Each test changes parts of the example file, so that the file has exactly the errors of those parts. A missing
 * default value has the path of its parameter, header or field, and the errors are in the order of the file.
 */
class TestOperationRulesTest {

	private static final String TEST = "/invoker/operations/@test";

	private static final String OPERATION_1 = "/invoker/operations/operation[1]";

	private static final String PARAMS_1 = OPERATION_1 + "/request/params";

	private static final String HEADERS_1 = OPERATION_1 + "/request/headers";

	private static final String BODY_2 = "/invoker/operations/operation[2]/request/body";

	private static final String FIELD_1 = BODY_2 + "/field[1]";

	/** The start tag of the operations, on the line 7; the test operation is the first operation. */
	private static final String OPERATIONS = "  <operations test=\"getTicket\">";

	/** The path parameter of the first request, with a default value. */
	private static final String TICKET_ID_WITH_DEFAULT = "<param name=\"ticketId\" in=\"path\" type=\"integer\" "
			+ "format=\"int64\">1</param>";

	/** The line 11 of the example file: the path parameter of the first request. */
	private static final String TICKET_ID = "          " + TICKET_ID_WITH_DEFAULT;

	/** The path parameter of the first request without a default value. */
	private static final String TICKET_ID_WITHOUT_DEFAULT = "<param name=\"ticketId\" in=\"path\"/>";

	/** The header of the first request, on the line 14; it has a value and no required flag. */
	private static final String HEADER = "          <header name=\"X-Api-Key\">{apiKey}</header>";

	/** The first field of the body of the first response, on the line 20. */
	private static final String RESPONSE_FIELD_ID = "<field name=\"id\" type=\"integer\" format=\"int64\"/>";

	/** The start tag of the response of the first operation, on the line 18. */
	private static final String RESPONSE_1 = "        <response status=\"200\">";

	/** The request of the second operation, on the line 29; it has no parameter and no header. */
	private static final String REQUEST_2 = "      <request method=\"POST\" url=\"{url}/tickets\">";

	/** The first field of the body of the second request, on the line 31; it is required and has no default value. */
	private static final String SUBJECT = "<field name=\"subject\" type=\"string\" required=\"true\"/>";

	@ParameterizedTest(name = "{0}")
	@MethodSource("unknownTestOperations")
	void checkGivesUnknownTestOperationAtTheTestAttributeWhenTheAttributeNamesNoOperation(String form, String test) {
		String file = example(OPERATIONS, operations(test));

		assertThat(errorsOf(file)).containsExactly(new Found(7, TEST, "unknown-test-operation"));
	}

	static Stream<Arguments> unknownTestOperations() {
		return Stream.of(
				arguments("an ID that no operation has", "deleteTicket"),
				arguments("the ID of an operation in another case", "GetTicket"),
				arguments("the name of an operation", "Get a ticket"),
				arguments("an empty ID", ""));
	}

	/** The first operation has a path parameter without a default value, but it is not the test operation. */
	@Test
	void checkGivesOnlyUnknownTestOperationWhenTheAttributeNamesNoOperationAndAnOperationHasNoDefaultValue() {
		String file = testOperation(params1(TICKET_ID_WITHOUT_DEFAULT), "deleteTicket");

		assertThat(errorsOf(file)).containsExactly(new Found(7, TEST, "unknown-test-operation"));
	}

	/** Without the attribute, no operation is the test operation, so a required part needs no default value. */
	@Test
	void checkGivesNoErrorWhenTheFileHasNoTestAttributeAndTheRequiredPartsOfARequestHaveNoDefaultValue() {
		String file = changed(
				changed(params1(TICKET_ID_WITHOUT_DEFAULT, "<param name=\"page\" in=\"query\" required=\"true\"/>"),
						HEADER, HEADER + "<header name=\"X-Tenant\" required=\"true\"/>"),
				OPERATIONS, "  <operations>");

		assertThat(errorsOf(file)).isEmpty();
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("pathParametersWithoutDefault")
	void checkGivesMissingTestDefaultAtTheParameterWhenAPathParameterOfTheTestOperationHasNoDefaultValue(String form,
			String param) {
		assertThat(errorsOf(params1(param)))
			.containsExactly(new Found(11, PARAMS_1 + "/param[1]", "missing-test-default"));
	}

	static Stream<Arguments> pathParametersWithoutDefault() {
		return Stream.of(
				arguments("no required flag",
						"<param name=\"ticketId\" in=\"path\" type=\"integer\" format=\"int64\"/>"),
				arguments("the required flag true", "<param name=\"ticketId\" in=\"path\" required=\"true\"/>"),
				arguments("the type string", "<param name=\"ticketId\" in=\"path\" type=\"string\"/>"),
				arguments("the type array, which has no default value",
						"<param name=\"ticketId\" in=\"path\" type=\"array\"><items type=\"string\"/></param>"));
	}

	/** A path parameter is required also with the flag {@code false}, which is an error of its own. */
	@Test
	void checkGivesMissingTestDefaultAndPathParameterNotRequiredWhenAPathParameterOfTheTestOperationHasTheFlagFalse() {
		String file = params1("<param name=\"ticketId\" in=\"path\" required=\"false\"/>");

		assertThat(errorsOf(file)).containsExactlyInAnyOrder(
				new Found(11, PARAMS_1 + "/param[1]/@required", "path-parameter-not-required"),
				new Found(11, PARAMS_1 + "/param[1]", "missing-test-default"));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("requiredQueryParametersWithoutDefault")
	void checkGivesMissingTestDefaultAtTheParameterWhenARequiredQueryParameterOfTheTestOperationHasNoDefaultValue(
			String form, String param) {
		String file = params1(TICKET_ID_WITH_DEFAULT, param);

		assertThat(errorsOf(file)).containsExactly(new Found(11, PARAMS_1 + "/param[2]", "missing-test-default"));
	}

	static Stream<Arguments> requiredQueryParametersWithoutDefault() {
		return Stream.of(
				arguments("the type integer", "<param name=\"page\" in=\"query\" type=\"integer\" required=\"true\"/>"),
				arguments("the type object, which has no default value",
						"<param name=\"filter\" in=\"query\" type=\"object\" required=\"true\"/>"));
	}

	@Test
	void checkGivesMissingTestDefaultAtTheHeaderWhenARequiredHeaderOfTheTestOperationHasNoValue() {
		String file = example(HEADER, HEADER + "<header name=\"X-Tenant\" required=\"true\"/>");

		assertThat(errorsOf(file)).containsExactly(new Found(14, HEADERS_1 + "/header[2]", "missing-test-default"));
	}

	/** The field {@code subject} of the second request is required and has no default value. */
	@Test
	void checkGivesMissingTestDefaultAtTheFieldWhenTheTestOperationIsTheSecondOperationOfTheExampleFile() {
		String file = example(OPERATIONS, operations("createTicket"));

		assertThat(errorsOf(file)).containsExactly(new Found(31, FIELD_1, "missing-test-default"));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("requiredFieldsWithoutDefault")
	void checkGivesMissingTestDefaultAtTheFieldWhenARequiredFieldOfTheTestOperationHasNoDefaultValue(String form,
			String field, String path) {
		assertThat(errorsOf(testBody(field))).containsExactly(new Found(31, path, "missing-test-default"));
	}

	static Stream<Arguments> requiredFieldsWithoutDefault() {
		return Stream.of(
				arguments("a string field", "<field name=\"note\" type=\"string\" required=\"true\"/>", FIELD_1),
				arguments("a field without a type", "<field name=\"note\" required=\"true\"/>", FIELD_1),
				arguments("an integer field", "<field name=\"count\" type=\"integer\" required=\"true\"/>", FIELD_1),
				arguments("a number field", "<field name=\"ratio\" type=\"number\" required=\"true\"/>", FIELD_1),
				arguments("a boolean field", "<field name=\"open\" type=\"boolean\" required=\"true\"/>", FIELD_1),
				arguments("a field that can be null",
						"<field name=\"note\" type=\"string\" nullable=\"true\" required=\"true\"/>", FIELD_1),
				arguments("a field of an optional object",
						"<field name=\"owner\" type=\"object\"><field name=\"id\" type=\"string\" required=\"true\"/>"
								+ "</field>",
						FIELD_1 + "/field[1]"),
				arguments("a field of a required object",
						"<field name=\"owner\" type=\"object\" required=\"true\"><field name=\"id\" type=\"string\" "
								+ "required=\"true\"/></field>",
						FIELD_1 + "/field[1]"),
				arguments("a field 3 levels deep",
						"<field name=\"a\" type=\"object\"><field name=\"b\" type=\"object\"><field name=\"c\" "
								+ "type=\"integer\" required=\"true\"/></field></field>",
						FIELD_1 + "/field[1]/field[1]"),
				arguments("a field of the items of a required array",
						"<field name=\"rows\" type=\"array\" required=\"true\"><items type=\"object\">"
								+ "<field name=\"id\" type=\"string\" required=\"true\"/></items></field>",
						FIELD_1 + "/items/field[1]"),
				arguments("a field of the items of the items of an array of arrays",
						"<field name=\"matrix\" type=\"array\" required=\"true\"><items type=\"array\">"
								+ "<items type=\"object\"><field name=\"id\" type=\"string\" required=\"true\"/>"
								+ "</items></items></field>",
						FIELD_1 + "/items/items/field[1]"),
				arguments("an indexed field of an array",
						"<field name=\"pair\" type=\"array\"><field index=\"0\" type=\"string\" required=\"true\"/>"
								+ "<items type=\"string\"/></field>",
						FIELD_1 + "/field[1]"));
	}

	/** The body of the second request is on the line 30. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("bodiesWithARequiredFieldWithoutDefault")
	void checkGivesMissingTestDefaultAtTheFieldWhenABodyOfAnyKindOfTheTestOperationHasARequiredFieldWithoutDefault(
			String form, String body, String path) {
		String file = testOperation(withRequestBody("        " + body), "createTicket");

		assertThat(errorsOf(file)).containsExactly(new Found(30, path, "missing-test-default"));
	}

	static Stream<Arguments> bodiesWithARequiredFieldWithoutDefault() {
		return Stream.of(
				arguments("a field of the items of a JSON body of the type array",
						"<body contentType=\"application/json\" type=\"array\"><items type=\"object\">"
								+ "<field name=\"id\" type=\"string\" required=\"true\"/></items></body>",
						BODY_2 + "/items/field[1]"),
				arguments("a field of a form body",
						"<body contentType=\"application/x-www-form-urlencoded\"><field name=\"state\" "
								+ "required=\"true\"/></body>",
						FIELD_1),
				arguments("a text field of a multipart body",
						"<body contentType=\"multipart/form-data\"><field name=\"comment\" type=\"string\" "
								+ "required=\"true\"/></body>",
						FIELD_1),
				arguments("a file field of a multipart body",
						"<body contentType=\"multipart/form-data\"><field name=\"file\" type=\"string\" "
								+ "format=\"binary\" required=\"true\"/></body>",
						FIELD_1),
				arguments("an attribute of an XML body",
						"<body contentType=\"application/xml\"><field name=\"ticket\" type=\"object\"><field "
								+ "name=\"@id\" type=\"string\" required=\"true\"/></field></body>",
						FIELD_1 + "/field[1]"));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("filesWithoutAMissingTestDefault")
	void checkGivesNoErrorWhenEachExaminedRequiredPartOfTheTestOperationHasADefaultValue(String form, String file) {
		assertThat(errorsOf(file)).isEmpty();
	}

	static Stream<Arguments> filesWithoutAMissingTestDefault() {
		return Stream.of(
				arguments("the example file", InvokerFiles.example()),
				arguments("the file with each part", InvokerFiles.eachPart("")),
				arguments("a placeholder as the default value of a path parameter",
						params1("<param name=\"ticketId\" in=\"path\" type=\"string\">{apiKey}</param>")),
				arguments("a placeholder as the value of a required header",
						example(HEADER, HEADER + "<header name=\"X-Tenant\" required=\"true\">{apiKey}</header>")),
				arguments("a placeholder as the default value of a required field",
						testBody("<field name=\"note\" type=\"string\" required=\"true\">{apiKey}</field>")),
				arguments("query parameters without the flag true and without a default value",
						params1(TICKET_ID_WITH_DEFAULT, "<param name=\"page\" in=\"query\" type=\"integer\"/>",
								"<param name=\"size\" in=\"query\" type=\"integer\" required=\"false\"/>")),
				arguments("headers without the flag true and without a value",
						example(HEADER,
								HEADER + "<header name=\"X-Trace\"/><header name=\"X-Debug\" required=\"false\"/>")),
				arguments("an optional field without a default value",
						testBody("<field name=\"note\" type=\"string\"/>")),
				arguments("a required object whose required field has a default value",
						testBody("<field name=\"owner\" type=\"object\" required=\"true\"><field name=\"id\" "
								+ "type=\"string\" required=\"true\">u1</field></field>")),
				arguments("a required array whose items have a simple type",
						testBody("<field name=\"labels\" type=\"array\" required=\"true\"><items type=\"string\"/>"
								+ "</field>")),
				arguments("a required header without a value in a response of the test operation",
						example(RESPONSE_1, RESPONSE_1 + "<headers><header name=\"X-Request-Id\" required=\"true\"/>"
								+ "</headers>")),
				arguments("a required field without a default value in a response of the test operation",
						example(RESPONSE_FIELD_ID,
								"<field name=\"id\" type=\"integer\" format=\"int64\" required=\"true\"/>")),
				arguments("a required query parameter without a default value in another operation",
						example(REQUEST_2,
								REQUEST_2 + "<params><param name=\"page\" in=\"query\" required=\"true\"/></params>")),
				arguments("a required header without a value in another operation",
						example(REQUEST_2,
								REQUEST_2 + "<headers><header name=\"X-Tenant\" required=\"true\"/></headers>")),
				arguments("a path parameter without a default value in another operation",
						testOperation(changed(params1(TICKET_ID_WITHOUT_DEFAULT), SUBJECT,
								"<field name=\"subject\" type=\"string\" required=\"true\">Printer</field>"),
								"createTicket")));
	}

	/** The operations end after their start tag, so the test operation names no operation. */
	@Test
	void checkGivesUnknownTestOperationAtTheTestAttributeWhenTheFileHasNoOperation() {
		String example = InvokerFiles.example();
		String file = example.substring(0, example.indexOf(OPERATIONS) + OPERATIONS.length())
				+ "\n  </operations>\n</invoker>\n";

		assertThat(errorsOf(file)).containsExactly(new Found(7, TEST, "unknown-test-operation"));
	}

	/**
	 * The rules of the fields do not apply to a body with a text or binary media type or with an incorrect media type,
	 * so the test operation has only the error of the body and no error of its required field.
	 */
	@ParameterizedTest(name = "{0}")
	@MethodSource("bodiesWithoutFieldRules")
	void checkGivesOnlyTheErrorOfTheBodyWhenTheBodyOfTheTestOperationHasNoFieldRulesAndARequiredFieldWithoutDefault(
			String form, String contentType, Found error) {
		String file = testOperation(withRequestBody("        <body contentType=\"" + contentType + "\"><field "
				+ "name=\"note\" type=\"string\" required=\"true\"/></body>"), "createTicket");

		assertThat(errorsOf(file)).containsExactly(error);
	}

	static Stream<Arguments> bodiesWithoutFieldRules() {
		return Stream.of(
				arguments("a text media type", "text/plain", new Found(30, BODY_2, "body-fields-not-allowed")),
				arguments("an incorrect media type", "json",
						new Found(30, BODY_2 + "/@contentType", "invalid-media-type")));
	}

	/** The parameter of the first request is before its header in the file. */
	@Test
	void checkGivesBothErrorsInTheOrderOfTheFileWhenAParameterAndAHeaderOfTheTestOperationHaveNoDefaultValue() {
		String file = changed(params1(TICKET_ID_WITHOUT_DEFAULT), HEADER,
				HEADER + "<header name=\"X-Tenant\" required=\"true\"/>");

		assertThat(errorsOf(file)).containsExactly(new Found(11, PARAMS_1 + "/param[1]", "missing-test-default"),
				new Found(14, HEADERS_1 + "/header[2]", "missing-test-default"));
	}

	/** Each field is on its own line, from the line 31. */
	@Test
	void checkGivesAnErrorForEachFieldInTheOrderOfTheFileWhenTwoRequiredFieldsOfTheTestOperationHaveNoDefaultValue() {
		String file = testBody(SUBJECT,
				"<field name=\"owner\" type=\"object\"><field name=\"id\" type=\"string\" required=\"true\"/></field>");

		assertThat(errorsOf(file)).containsExactly(new Found(31, FIELD_1, "missing-test-default"),
				new Found(32, BODY_2 + "/field[2]/field[1]", "missing-test-default"));
	}

	/** The start tag of the operations with the attribute {@code test}. */
	private static String operations(String test) {
		return "  <operations test=\"" + test + "\">";
	}

	/** The file with another test operation; the file has the start tag of the operations of the example file. */
	private static String testOperation(String file, String test) {
		return changed(file, OPERATIONS, operations(test));
	}

	/**
	 * The example file with the parameters in place of the path parameter of the first request, on the line 11; the
	 * first request is the request of the test operation.
	 */
	private static String params1(String... params) {
		return example(TICKET_ID, "          " + String.join("", params));
	}

	/**
	 * The example file with the second operation as the test operation and a JSON body of its request: the body on the
	 * line 30, and each field on its own line from the line 31.
	 */
	private static String testBody(String... fields) {
		StringBuilder body = new StringBuilder("        <body contentType=\"application/json\">\n");
		for (String field : fields) {
			body.append("          ").append(field).append('\n');
		}
		return testOperation(withRequestBody(body.append("        </body>").toString()), "createTicket");
	}

}
