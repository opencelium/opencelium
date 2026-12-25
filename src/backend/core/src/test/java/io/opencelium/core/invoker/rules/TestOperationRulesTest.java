package io.opencelium.core.invoker.rules;

import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import io.opencelium.core.invoker.check.InvokerCheckRun.Found;
import io.opencelium.core.testsupport.fixture.InvokerFiles;

import static io.opencelium.core.invoker.check.InvokerCheckRun.authentication;
import static io.opencelium.core.invoker.check.InvokerCheckRun.changed;
import static io.opencelium.core.invoker.check.InvokerCheckRun.errorsOf;
import static io.opencelium.core.invoker.check.InvokerCheckRun.example;
import static io.opencelium.core.invoker.check.InvokerCheckRun.withRequestBody;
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
 * <li>An authentication step also runs without input from a workflow, so the same rule applies to the request of each
 * authentication step, with the error {@code missing-step-default}. It applies also in a file without a test operation
 * and in a file whose test operation is unknown, and the test operation keeps its own error code.</li>
 * <li>The responses of the test operation and the requests of the other operations are not examined.</li>
 * </ul>
 * Each test changes parts of the example file, or of the example file of the authentication for a step, so that the
 * file has exactly the errors of those parts. A missing default value has the path of its parameter, header or field,
 * and the errors are in the order of the file.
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

	/** The first authentication step of the example file of the authentication, from the line 12. */
	private static final String STEP_1 = "/invoker/authentication/operation[1]";

	/** The second authentication step of the example file of the authentication, from the line 21. */
	private static final String STEP_2 = "/invoker/authentication/operation[2]";

	/** The start tag of the first step and of its request, on the lines 12 and 13; the request has a form body. */
	private static final String STEP_1_REQUEST = "    <operation id=\"method-A\">\n"
			+ "      <request method=\"POST\" url=\"{url}/oauth2/token\">";

	/** The second field of the form body of the first step, on the line 16. */
	private static final String STEP_1_FIELD = "<field name=\"password\">{password}</field>";

	/** The field of the JSON body of the second step, on the line 24. */
	private static final String STEP_2_FIELD = "<field name=\"grant_type\">{group}</field>";

	/** The test operation of the example file of the authentication, from the line 30. */
	private static final String AUTHENTICATION_OPERATION = "/invoker/operations/operation[1]";

	/** The start tag of the operations of the example file of the authentication, on the line 29. */
	private static final String AUTHENTICATION_OPERATIONS = "  <operations test=\"getUsers\">";

	/** The header of the test operation of the example file of the authentication, on the line 32. */
	private static final String AUTHENTICATION_OPERATION_HEADER = "<header name=\"Authorization\">{token}</header>";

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
						new Found(30, BODY_2 + "/@contentType", "invalid-media-type")),
				arguments("a media type with a character outside ISO-8859-1", "application/json; note=\u0416",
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

	/**
	 * A required header without a value in the first authentication step. A step runs
	 * without input from a workflow, so the rule of the test operation applies to it, with its own error code.
	 */
	@Test
	void checkGivesMissingStepDefaultAtTheHeaderWhenARequiredHeaderOfAnAuthenticationStepHasNoValue() {
		String file = step1Request("<headers><header name=\"X-Tenant\" required=\"true\"/></headers>");

		assertThat(errorsOf(file))
			.containsExactly(new Found(13, STEP_1 + "/request/headers/header[1]", "missing-step-default"));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("stepParametersWithoutDefault")
	void checkGivesMissingStepDefaultAtTheParameterWhenARequiredParameterOfAnAuthenticationStepHasNoDefaultValue(
			String form, String url, String params) {
		String file = authentication(STEP_1_REQUEST, STEP_1_REQUEST.replace("{url}/oauth2/token", url) + params);

		assertThat(errorsOf(file))
			.containsExactly(new Found(13, STEP_1 + "/request/params/param[1]", "missing-step-default"));
	}

	static Stream<Arguments> stepParametersWithoutDefault() {
		return Stream.of(
				arguments("a required query parameter", "{url}/oauth2/token",
						"<params><param name=\"scope\" in=\"query\" required=\"true\"/></params>"),
				arguments("a path parameter", "{url}/oauth2/:realm/token",
						"<params><param name=\"realm\" in=\"path\"/></params>"));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("stepFieldsWithoutDefault")
	void checkGivesMissingStepDefaultAtTheFieldWhenARequiredFieldOfAnAuthenticationStepHasNoDefaultValue(String form,
			String part, String changed, int line, String path) {
		assertThat(errorsOf(authentication(part, changed))).containsExactly(new Found(line, path,
				"missing-step-default"));
	}

	static Stream<Arguments> stepFieldsWithoutDefault() {
		return Stream.of(
				arguments("a field of the form body of the first step", STEP_1_FIELD,
						STEP_1_FIELD + "<field name=\"client_id\" required=\"true\"/>", 16,
						STEP_1 + "/request/body/field[3]"),
				arguments("a field of an object in the JSON body of the second step", STEP_2_FIELD,
						STEP_2_FIELD + "<field name=\"client\" type=\"object\"><field name=\"id\" type=\"string\" "
								+ "required=\"true\"/></field>",
						24, STEP_2 + "/request/body/field[2]/field[1]"),
				arguments("a field of the items of a required array in the JSON body of the second step", STEP_2_FIELD,
						STEP_2_FIELD + "<field name=\"scopes\" type=\"array\" required=\"true\"><items "
								+ "type=\"object\"><field name=\"id\" type=\"string\" required=\"true\"/></items>"
								+ "</field>",
						24, STEP_2 + "/request/body/field[2]/items/field[1]"));
	}

	/**
	 * The step and the test operation both have a required header without a value: the step gets the error of a step,
	 * and the test operation keeps the error of the test operation.
	 */
	@Test
	void checkGivesMissingStepDefaultAndMissingTestDefaultWhenAStepAndTheTestOperationLackAValueOfARequiredHeader() {
		String file = changed(step1Request("<headers><header name=\"X-Tenant\" required=\"true\"/></headers>"),
				AUTHENTICATION_OPERATION_HEADER,
				AUTHENTICATION_OPERATION_HEADER + "<header name=\"X-Tenant\" required=\"true\"/>");

		assertThat(errorsOf(file)).containsExactly(
				new Found(13, STEP_1 + "/request/headers/header[1]", "missing-step-default"),
				new Found(32, AUTHENTICATION_OPERATION + "/request/headers/header[2]", "missing-test-default"));
	}

	/**
	 * A new operation on the line 36, which is not the test operation, has a required header without a value, and
	 * the step has one too: only the step has an error.
	 */
	@Test
	void checkGivesMissingStepDefaultOnlyAtTheStepWhenAnotherOperationAlsoHasARequiredHeaderWithoutValue() {
		String file = changed(step1Request("<headers><header name=\"X-Tenant\" required=\"true\"/></headers>"),
				"  </operations>", "<operation id=\"getGroups\" name=\"Get groups\"><request method=\"GET\" "
						+ "url=\"{url}/groups\"><headers><header name=\"X-Tenant\" required=\"true\"/></headers>"
						+ "</request><responses><response status=\"200\"/></responses></operation>\n  </operations>");

		assertThat(errorsOf(file))
			.containsExactly(new Found(13, STEP_1 + "/request/headers/header[1]", "missing-step-default"));
	}

	/** Each authentication step runs without input, also in a file without a test operation. */
	@Test
	void checkGivesMissingStepDefaultWhenTheFileHasNoTestAttributeAndAStepHasARequiredHeaderWithoutValue() {
		String file = changed(step1Request("<headers><header name=\"X-Tenant\" required=\"true\"/></headers>"),
				AUTHENTICATION_OPERATIONS, "  <operations>");

		assertThat(errorsOf(file))
			.containsExactly(new Found(13, STEP_1 + "/request/headers/header[1]", "missing-step-default"));
	}

	/** The attribute {@code test} names no operation, and that error does not hide the error of the step. */
	@Test
	void checkGivesUnknownTestOperationAndMissingStepDefaultWhenTheTestAttributeNamesNoOperationAndAStepHasNoDefault() {
		String file = changed(step1Request("<headers><header name=\"X-Tenant\" required=\"true\"/></headers>"),
				AUTHENTICATION_OPERATIONS, "  <operations test=\"getGroups\">");

		assertThat(errorsOf(file)).containsExactly(
				new Found(13, STEP_1 + "/request/headers/header[1]", "missing-step-default"),
				new Found(29, TEST, "unknown-test-operation"));
	}

	/** The start tag of the operations with the attribute {@code test}. */
	private static String operations(String test) {
		return "  <operations test=\"" + test + "\">";
	}

	/** @return the example file of the authentication with the text after the start tag of the first request */
	private static String step1Request(String text) {
		return authentication(STEP_1_REQUEST, STEP_1_REQUEST + text);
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
