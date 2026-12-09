package io.opencelium.core.invoker.json;

import java.math.BigDecimal;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;

import io.opencelium.core.testsupport.fixture.InvokerFiles;

import static io.opencelium.core.invoker.check.InvokerCheckRun.changed;
import static io.opencelium.core.invoker.check.InvokerCheckRun.example;
import static io.opencelium.core.invoker.check.InvokerCheckRun.invokerOf;
import static io.opencelium.core.invoker.check.InvokerCheckRun.jsonOf;
import static io.opencelium.core.invoker.check.InvokerCheckRun.withRequestBody;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The JSON form of a valid file gives each request and each response with a body of the kinds JSON, XML, form and
 * multipart a sample body in the field {@code body}, directly after the field {@code schema}. The workflow editor shows
 * it, so that a user can click a path in it. A text or binary body, and a request or a response without a body, has no
 * field {@code body}. The sample is built from the fields and their default values:
 * <ul>
 * <li>An object, also a body without a type, is a JSON object with 1 key for each named child field, in the order of
 * the file. The key is the name of the field as it is, also {@code @id}, {@code #text} and {@code p:item} in an XML
 * body.</li>
 * <li>An array is the samples of its indexed fields in the order of their indexes, and then 1 element from
 * {@code items}. The name of an indexed field of an XML body is not in the sample.</li>
 * <li>A field with a default value gives the value in its JSON type, with each digit of a number. A default value that
 * is 1 placeholder stays the text of the placeholder.</li>
 * <li>A field or {@code items} of another type without a default value, also a file of a multipart body, is
 * {@code null}. An object field without child fields is an empty object.</li>
 * </ul>
 * Each test changes the bodies of the example file and reads the JSON form, as the check endpoint writes it.
 */
class SampleBodyTest {

	private static final String REQUEST_1 = "/operations/0/request";

	private static final String RESPONSE_1 = "/operations/0/responses/0";

	private static final String REQUEST_2 = "/operations/1/request";

	private static final String RESPONSE_2 = "/operations/1/responses/0";

	private static final String SAMPLE = "body";

	@Test
	void checkGivesTheSampleBodyOfTheResponseAndOfTheRequestWhenTheFileIsTheExampleFile() {
		JsonNode invoker = invokerOf(InvokerFiles.example());

		assertSample(invoker.at(RESPONSE_1), "{ \"id\": null, \"labels\": [ null ] }");
		assertSample(invoker.at(REQUEST_2), "{ \"subject\": null, \"priority\": 3 }");
	}

	@Test
	void checkGivesASampleBodyOnlyToTheRequestsAndResponsesWithABodyWhenTheFileIsTheExampleFile() {
		JsonNode invoker = invokerOf(InvokerFiles.example());

		assertThat(invoker.at(RESPONSE_1).has(SAMPLE)).as("the response with a body has a sample body").isTrue();
		assertThat(invoker.at(REQUEST_2).has(SAMPLE)).as("the request with a body has a sample body").isTrue();
		assertThat(invoker.at(REQUEST_1).has(SAMPLE)).as("the request without a body has a sample body").isFalse();
		assertThat(invoker.at(RESPONSE_2).has(SAMPLE)).as("the response without a body has a sample body").isFalse();
	}

	@Test
	void checkPutsTheSampleBodyDirectlyAfterTheSchemaWhenARequestAndAResponseHaveABody() {
		String file = changed(
				example("        <response status=\"200\">",
						"        <response status=\"200\"><headers><header name=\"X-Request-Id\"/></headers>"),
				"      <request method=\"POST\" url=\"{url}/tickets\">",
				"      <request method=\"POST\" url=\"{url}/tickets\"><params><param name=\"draft\" in=\"query\" "
						+ "type=\"boolean\">false</param></params><headers><header name=\"X-Trace\"/></headers>");

		JsonNode invoker = invokerOf(file);

		assertThat(invoker.at(REQUEST_2).propertyNames()).as("the fields of the request")
			.containsExactly("method", "url", "params", "headers", "schema", SAMPLE);
		assertThat(invoker.at(RESPONSE_1).propertyNames()).as("the fields of the response")
			.containsExactly("status", "headers", "schema", SAMPLE, "errorIfs");
	}

	/** The body of the response is JSON, so only the request has no sample body. */
	@ParameterizedTest(name = "contentType=\"{0}\"")
	@ValueSource(strings = { "text/plain", "text/html; charset=utf-8", "application/octet-stream", "image/png",
			"application/pdf" })
	void checkGivesTheSchemaAndNoSampleBodyWhenTheBodyHasATextOrBinaryMediaType(String contentType) {
		JsonNode invoker = invokerOf(withRequestBody("        <body contentType=\"" + contentType + "\"/>"));

		assertSample(invoker.at(RESPONSE_1), "{ \"id\": null, \"labels\": [ null ] }");
		assertThat(invoker.at(REQUEST_2 + "/schema/contentType").asString()).as("the media type of the schema")
			.isEqualTo(contentType);
		assertThat(invoker.at(REQUEST_2).has(SAMPLE)).as("the request has a sample body").isFalse();
	}

	@Test
	void checkGivesAnObjectWithAKeyForEachFieldInTheOrderOfTheFileWhenAJsonBodyHasNestedObjectsAndArrays() {
		String body = bodyElement("<body contentType=\"application/json\" type=\"object\">",
				"<field name=\"zeta\" type=\"string\"/>",
				"<field name=\"ticket\" type=\"object\">",
				"  <field name=\"id\" type=\"integer\"/>",
				"  <field name=\"owner\" type=\"object\"><field name=\"name\" type=\"string\"/></field>",
				"  <field name=\"watchers\" type=\"object\"/>",
				"</field>",
				"<field name=\"alpha\"/>",
				"<field name=\"matrix\" type=\"array\"><items type=\"array\"><items type=\"integer\"/></items></field>",
				"<field name=\"notes\" type=\"array\"><items type=\"object\"><field name=\"text\" type=\"string\"/>"
						+ "<field name=\"tags\" type=\"array\"><items type=\"string\"/></field></items></field>",
				"<field name=\"grid\" type=\"array\"><items type=\"array\"><field index=\"0\" type=\"string\"/>"
						+ "<items type=\"number\"/></items></field>");

		JsonNode invoker = invokerOf(withRequestBody(body));

		assertSample(invoker.at(REQUEST_2), """
				{
				  "zeta": null,
				  "ticket": { "id": null, "owner": { "name": null }, "watchers": {} },
				  "alpha": null,
				  "matrix": [ [ null ] ],
				  "notes": [ { "text": null, "tags": [ null ] } ],
				  "grid": [ [ null, null ] ]
				}
				""");
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("objectsWithoutAField")
	void checkGivesAnEmptyObjectWhenAnObjectHasNoField(String form, String body, String sample) {
		JsonNode invoker = invokerOf(withRequestBody("        " + body));

		assertSample(invoker.at(REQUEST_2), sample);
	}

	static Stream<Arguments> objectsWithoutAField() {
		return Stream.of(
				arguments("a JSON body without a type", "<body contentType=\"application/json\"/>", "{}"),
				arguments("a JSON body of the type object", "<body contentType=\"application/json\" type=\"object\"/>",
						"{}"),
				arguments("items of the type object of an array field",
						"<body contentType=\"application/json\"><field name=\"rows\" type=\"array\">"
								+ "<items type=\"object\"/></field></body>",
						"{ \"rows\": [ {} ] }"),
				arguments("items of the type object of an array body",
						"<body contentType=\"application/json\" type=\"array\"><items type=\"object\"/></body>",
						"[ {} ]"));
	}

	@Test
	void checkGivesTheIndexedFieldsInTheOrderOfTheirIndexesAndThenOneElementWhenAnArrayHasIndexedFieldsAndItems() {
		String body = bodyElement("<body contentType=\"application/json\">",
				"<field name=\"row\" type=\"array\">",
				"  <field index=\"2\" type=\"boolean\">true</field>",
				"  <field index=\"0\" type=\"integer\">7</field>",
				"  <field index=\"1\" type=\"string\">second</field>",
				"  <items type=\"object\"><field name=\"id\" type=\"integer\"/></items>",
				"</field>");

		JsonNode invoker = invokerOf(withRequestBody(body));

		assertSample(invoker.at(REQUEST_2), "{ \"row\": [ 7, \"second\", true, { \"id\": null } ] }");
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("arrayBodies")
	void checkGivesAnArrayWhenTheBodyHasTheTypeArray(String form, String body, String sample) {
		JsonNode invoker = invokerOf(withRequestBody("        " + body));

		assertSample(invoker.at(REQUEST_2), sample);
	}

	static Stream<Arguments> arrayBodies() {
		return Stream.of(
				arguments("items of the type object",
						"<body contentType=\"application/json\" type=\"array\"><items type=\"object\">"
								+ "<field name=\"id\" type=\"integer\"/></items></body>",
						"[ { \"id\": null } ]"),
				arguments("indexed fields and items of the type array",
						"<body contentType=\"application/json\" type=\"array\"><field index=\"1\" type=\"string\">second"
								+ "</field><field index=\"0\" type=\"object\"><field name=\"id\" type=\"integer\">1</field>"
								+ "</field><items type=\"array\"><items type=\"string\"/></items></body>",
						"[ { \"id\": 1 }, \"second\", [ null ] ]"));
	}

	/** The placeholders name the items {@code apiKey} and {@code count} of the config. */
	@Test
	void checkGivesEachDefaultValueInItsJsonTypeAndEachPlaceholderAsItsTextWhenTheFieldsHaveDefaultValues() {
		String body = bodyElement("<body contentType=\"application/json\">",
				"<field name=\"text\" type=\"string\">Open</field>",
				"<field name=\"plain\">as is</field>",
				"<field name=\"count\" type=\"integer\">3</field>",
				"<field name=\"ratio\" type=\"number\" format=\"double\">0.5</field>",
				"<field name=\"open\" type=\"boolean\">true</field>",
				"<field name=\"closed\" type=\"boolean\">false</field>",
				"<field name=\"key\" type=\"string\">{apiKey}</field>",
				"<field name=\"limit\" type=\"integer\" format=\"int32\">{count}</field>",
				"<field name=\"share\" type=\"number\">{count}</field>",
				"<field name=\"flag\" type=\"boolean\">{count}</field>",
				"<field name=\"empty\" type=\"string\"/>",
				"<field name=\"maybe\" type=\"integer\" nullable=\"true\" required=\"true\"/>");

		JsonNode invoker = invokerOf(withCountItem(withRequestBody(body)));

		assertSample(invoker.at(REQUEST_2), """
				{
				  "text": "Open", "plain": "as is", "count": 3, "ratio": 0.5, "open": true, "closed": false,
				  "key": "{apiKey}", "limit": "{count}", "share": "{count}", "flag": "{count}",
				  "empty": null, "maybe": null
				}
				""");
	}

	@Test
	void checkKeepsEachDigitOfADefaultValueWhenTheNumberHasMoreDigitsThanALongOrADouble() {
		String serial = "123456789012345678901234567890";
		String amount = "12345678901234567890.25";
		String tiny = "0.1000000000000000055511151231257827021181583404541015625";
		String body = bodyElement("<body contentType=\"application/json\">",
				"<field name=\"serial\" type=\"integer\">" + serial + "</field>",
				"<field name=\"amount\" type=\"number\">" + amount + "</field>",
				"<field name=\"tiny\" type=\"number\">" + tiny + "</field>");

		JsonNode sample = sampleOf(invokerOf(withRequestBody(body)).at(REQUEST_2));

		assertThat(sample.path("serial").decimalValue()).as("the integer").isEqualByComparingTo(new BigDecimal(serial));
		assertThat(sample.path("amount").decimalValue()).as("the number").isEqualByComparingTo(new BigDecimal(amount));
		assertThat(sample.path("tiny").decimalValue()).as("the small number").isEqualByComparingTo(new BigDecimal(tiny));
	}

	@ParameterizedTest(name = "contentType=\"{0}\"")
	@ValueSource(strings = { "application/xml", "text/xml", "application/soap+xml" })
	void checkGivesEachNameAsItIsAndNoNameOfAnIndexedFieldWhenTheBodyIsAnXmlBody(String contentType) {
		String body = bodyElement("<body contentType=\"" + contentType + "\">",
				"<field name=\"p:ticket\" type=\"object\">",
				"  <field name=\"@xmlns:p\" type=\"string\">urn:example:desk</field>",
				"  <field name=\"@id\" type=\"integer\">7</field>",
				"  <field name=\"#text\" type=\"string\">Open</field>",
				"  <field name=\"p:labels\" type=\"array\">",
				"    <field name=\"p:entry\" index=\"0\" type=\"string\">first</field>",
				"    <items type=\"string\"/>",
				"  </field>",
				"  <field name=\"p:owner\" type=\"object\"><field name=\"@ref\" type=\"string\"/></field>",
				"</field>");

		JsonNode invoker = invokerOf(withRequestBody(body));

		assertSample(invoker.at(REQUEST_2), """
				{
				  "p:ticket": {
				    "@xmlns:p": "urn:example:desk", "@id": 7, "#text": "Open",
				    "p:labels": [ "first", null ],
				    "p:owner": { "@ref": null }
				  }
				}
				""");
		assertThat(sampleOf(invoker.at(REQUEST_2)).toString()).as("the sample body").doesNotContain("p:entry");
	}

	/** The braces of the query are plain text, so the query names no item of the config. */
	@Test
	void checkGivesAnObjectWithTheQueryTextWhenTheBodyIsAGraphqlBody() {
		String body = bodyElement("<body contentType=\"application/json\" graphql=\"true\">",
				"<field name=\"query\" type=\"string\">query { ticket(id: 1) { id subject } }</field>",
				"<field name=\"variables\" type=\"object\"><field name=\"id\" type=\"integer\">1</field></field>",
				"<field name=\"operationName\"/>");

		JsonNode invoker = invokerOf(withRequestBody(body));

		assertSample(invoker.at(REQUEST_2), """
				{ "query": "query { ticket(id: 1) { id subject } }", "variables": { "id": 1 }, "operationName": null }
				""");
	}

	@Test
	void checkGivesAnObjectWhenTheBodyIsAFormBody() {
		String body = bodyElement("<body contentType=\"application/x-www-form-urlencoded\">",
				"<field name=\"state\" type=\"string\">open</field>",
				"<field name=\"page\" type=\"integer\">1</field>",
				"<field name=\"tags\" type=\"array\"><items type=\"string\"/></field>");

		JsonNode invoker = invokerOf(withRequestBody(body));

		assertSample(invoker.at(REQUEST_2), "{ \"state\": \"open\", \"page\": 1, \"tags\": [ null ] }");
	}

	@Test
	void checkGivesNullForEachFileWhenTheBodyIsAMultipartBody() {
		String body = bodyElement("<body contentType=\"multipart/form-data\">",
				"<field name=\"file\" type=\"string\" format=\"binary\" required=\"true\"/>",
				"<field name=\"files\" type=\"array\"><items type=\"string\" format=\"binary\"/></field>",
				"<field name=\"comment\" type=\"string\">Upload</field>");

		JsonNode invoker = invokerOf(withRequestBody(body));

		assertSample(invoker.at(REQUEST_2), "{ \"file\": null, \"files\": [ null ], \"comment\": \"Upload\" }");
	}

	/**
	 * The sample body is compared as JSON text, so the comparison sees the order of the keys and each digit of a
	 * number.
	 *
	 * @param owner  the JSON form of a request or a response
	 * @param sample the expected sample body as a JSON text
	 */
	private static void assertSample(JsonNode owner, String sample) {
		assertThat(sampleOf(owner).toString()).as("the sample body").isEqualTo(jsonOf(sample).toString());
	}

	/** @return the field {@code body} of the JSON form of a request or a response, which must have it */
	private static JsonNode sampleOf(JsonNode owner) {
		assertThat(owner.has(SAMPLE)).as("the request or the response has the field body").isTrue();
		return owner.get(SAMPLE);
	}

	/**
	 * The text of a body element in place of the body of the second request: the start tag, each line indented under
	 * it, and the end tag.
	 */
	private static String bodyElement(String startTag, String... lines) {
		StringBuilder body = new StringBuilder("        ").append(startTag).append('\n');
		for (String line : lines) {
			body.append("          ").append(line).append('\n');
		}
		return body.append("        </body>").toString();
	}

	/** The file with the public item {@code count} after the item {@code apiKey}. */
	private static String withCountItem(String file) {
		String apiKey = "    <item name=\"apiKey\" access=\"protected\" required=\"true\"/>";
		return changed(file, apiKey, apiKey + "<item name=\"count\" access=\"public\">3</item>");
	}

}
