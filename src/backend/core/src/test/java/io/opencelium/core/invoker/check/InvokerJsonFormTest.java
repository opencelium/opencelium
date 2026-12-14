package io.opencelium.core.invoker.check;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;

import org.json.JSONException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.skyscreamer.jsonassert.JSONAssert;
import org.skyscreamer.jsonassert.JSONCompareMode;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import io.opencelium.core.invoker.model.CheckResult;
import io.opencelium.core.settings.SettingReader;
import io.opencelium.core.testsupport.fixture.InvokerFiles;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * The check result of a valid invoker file holds its JSON form in the field {@code invoker}, as the check endpoint
 * writes it, and no field {@code errors}. The JSON form has the names of the XML form:
 * <ol>
 * <li>An attribute becomes a field. A list element becomes an array with its name, and an attribute of a list element
 * is a field of the parent object, for example {@code test}. An empty list element is an empty array.</li>
 * <li>A child element that repeats without a list element becomes an array with the plural name, the name and an
 * {@code s}: {@code fields} and {@code errorIfs}.</li>
 * <li>An element with only a text becomes a string, for example {@code name} and each {@code tag}. In the other
 * elements the text is the field {@code value}. Another child element becomes an object with its name.</li>
 * <li>A value has the JSON type of its type, and a number keeps its exact value. Only the formats {@code int32} and
 * {@code int64} limit a value: a text with another format, for example {@code date}, stays the text.</li>
 * <li>The element {@code body} becomes the field {@code schema}. The field {@code body} after it holds a sample body
 * from the fields and their default values.</li>
 * </ol>
 * An attribute or an element that the file does not give is not in the JSON form. The order of the child elements in
 * the file does not change the JSON form, and an array keeps the order of its elements in the file. The text of an
 * element is the text after the XML reader: an entity and a CDATA section give their characters, and a comment gives
 * nothing.
 * <p>
 * The element {@code authentication} becomes the array {@code authentication} of operations. A private item gives its
 * text in the field {@code value}. The {@code lifetime} of an item is a number for a whole number of seconds, and a
 * string for a step reference.
 * <p>
 * The element {@code pagination} of an operation becomes the object {@code pagination}, with a field for each
 * attribute that the file gives. An operation without the element has no field {@code pagination}.
 */
class InvokerJsonFormTest {

	/** Reads each number as a decimal, so that the test sees each digit of the JSON text. */
	private static final JsonMapper EXACT = JsonMapper.builder()
		.enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
		.build();

	private static final JsonMapper JSON = JsonMapper.builder().build();

	/** The check of a file reads no setting; the read of the limit is a part of the endpoint. */
	private final InvokerCheckService check = new InvokerCheckService(mock(SettingReader.class),
			new InvokerFileParser());

	@Test
	void checkGivesTheJsonFormWithASchemaAndASampleForEachBodyWhenTheFileIsTheExampleFile() throws JSONException {
		JSONAssert.assertEquals(validResult(InvokerFiles.exampleJsonForm()), resultOf(InvokerFiles.example()),
				JSONCompareMode.STRICT);
	}

	@Test
	void checkGivesTheJsonFormOfEachElementAndAttributeWhenTheFileHasEachPartOfTheFormat() throws JSONException {
		JSONAssert.assertEquals(validResult(InvokerFiles.eachPartJsonForm("")), resultOf(InvokerFiles.eachPart("")),
				JSONCompareMode.STRICT);
	}

	@Test
	void checkGivesTheJsonFormWithEachStepAndTheTextOfEachPrivateItemWhenTheFileHasAuthenticationSteps()
			throws JSONException {
		JSONAssert.assertEquals(validResult(InvokerFiles.authenticationExampleJsonForm()),
				resultOf(InvokerFiles.authenticationExample()), JSONCompareMode.STRICT);
	}

	@Test
	void checkGivesThePaginationAsAnObjectOfItsOperationWhenAnOperationHasAPagination() throws JSONException {
		JSONAssert.assertEquals(validResult(InvokerFiles.paginationExampleJsonForm()),
				resultOf(InvokerFiles.paginationExample()), JSONCompareMode.STRICT);
	}

	@Test
	void checkGivesTheLifetimeAsANumberWhenTheLifetimeIsAWholeNumberOfSeconds() {
		JsonNode lifetime = invokerOf(InvokerFiles.authenticationExample()).at("/config/5/lifetime");

		assertThat(lifetime.isIntegralNumber()).as("the lifetime %s is a whole number", lifetime).isTrue();
		assertThat(lifetime.intValue()).isEqualTo(3600);
	}

	@Test
	void checkGivesTheLifetimeAsAStringWhenTheLifetimeIsAStepReference() {
		String file = InvokerCheckRun.changed(InvokerFiles.authenticationExample(), "lifetime=\"3600\"",
				"lifetime=\"{#method-B.body.$.expires_in}\"");

		JsonNode lifetime = invokerOf(file).at("/config/5/lifetime");

		assertThat(lifetime.isString()).as("the lifetime %s is a string", lifetime).isTrue();
		assertThat(lifetime.asString()).isEqualTo("{#method-B.body.$.expires_in}");
	}

	@Test
	void checkGivesTheEncodeAndTheTextWhenAComputedItemHasEncode() throws JSONException {
		String item = "    <item name=\"group\" access=\"private\">{#method-A.body.$.admin}</item>";
		String file = InvokerCheckRun.changed(InvokerFiles.authenticationExample(), item,
				item + "<item name=\"basicAuth\" access=\"private\" encode=\"base64\">{username}:{password}</item>");

		JsonNode basicAuth = invokerOf(file).at("/config/5");

		JSONAssert.assertEquals("""
				{ "name": "basicAuth", "access": "private", "encode": "base64", "value": "{username}:{password}" }
				""", basicAuth.toString(), JSONCompareMode.STRICT);
	}

	/** The example file with the child elements and the attributes of each element in another order. */
	@Test
	void checkGivesTheSameJsonFormWhenTheChildElementsAreInAnotherOrder() throws JSONException {
		String file = """
				<invoker formatVersion="1">
				  <operations test="getTicket">
				    <operation name="Get a ticket" id="getTicket">
				      <responses>
				        <response status="200">
				          <errorIf path="body.$.error" exists="true"/>
				          <errorIf contains="Invalid session"/>
				          <body contentType="application/json">
				            <field type="integer" format="int64" name="id"/>
				            <field name="labels" type="array"><items type="string"/></field>
				          </body>
				        </response>
				      </responses>
				      <request url="{url}/tickets/:ticketId" method="GET">
				        <headers>
				          <header name="X-Api-Key">{apiKey}</header>
				        </headers>
				        <params>
				          <param format="int64" type="integer" in="path" name="ticketId">1</param>
				        </params>
				      </request>
				    </operation>
				    <operation id="createTicket" name="Create a ticket">
				      <responses>
				        <response status="201"/>
				      </responses>
				      <request method="POST" url="{url}/tickets">
				        <body contentType="application/json">
				          <field name="subject" type="string" required="true"/>
				          <field name="priority" type="integer">3</field>
				        </body>
				      </request>
				    </operation>
				  </operations>
				  <config>
				    <item required="true" access="public" name="url">https://desk.example.com</item>
				    <item name="apiKey" access="protected" required="true"/>
				  </config>
				  <name>Example Desk</name>
				</invoker>
				""";

		JSONAssert.assertEquals(validResult(InvokerFiles.exampleJsonForm()), resultOf(file), JSONCompareMode.STRICT);
	}

	@Test
	void checkGivesAnEmptyArrayForEachEmptyListElementWhenConfigAndOperationsAreEmpty() throws JSONException {
		String file = """
				<invoker formatVersion="1">
				  <name>Empty Desk</name>
				  <config/>
				  <operations></operations>
				</invoker>
				""";

		JSONAssert.assertEquals(
				validResult("{ \"formatVersion\": 1, \"name\": \"Empty Desk\", \"config\": [], \"operations\": [] }"),
				resultOf(file), JSONCompareMode.STRICT);
	}

	/** The integer has more digits than a {@code long}, and the number has more digits than a {@code double}. */
	@Test
	void checkKeepsTheExactValueOfEachNumberWhenItHasMoreDigitsThanALongOrADouble() {
		String serial = "123456789012345678901234567890";
		String amount = "0.1000000000000000055511151231257827021181583404541015625";
		String file = """
				<invoker formatVersion="1">
				  <name>Exact Desk</name>
				  <config/>
				  <operations>
				    <operation id="addAmount" name="Add an amount">
				      <request method="POST" url="https://desk.example.com/amounts">
				        <params>
				          <param name="serial" in="query" type="integer">%s</param>
				        </params>
				        <body contentType="application/json">
				          <field name="amount" type="number">%s</field>
				        </body>
				      </request>
				      <responses>
				        <response status="201"/>
				      </responses>
				    </operation>
				  </operations>
				</invoker>
				""".formatted(serial, amount);

		JsonNode request = invokerOf(file).at("/operations/0/request");

		assertThat(request.at("/params/0/value").decimalValue()).as("the integer")
			.isEqualByComparingTo(new BigDecimal(serial));
		assertThat(request.at("/schema/fields/0/value").decimalValue()).as("the number")
			.isEqualByComparingTo(new BigDecimal(amount));
	}

	/** The limit counts characters, not bytes: each {@code ä} has 2 bytes in UTF-8. */
	@ParameterizedTest(name = "100 times {0}")
	@ValueSource(strings = { "x", "ä" })
	void checkGivesTheJsonFormWithTheNameWhenTheNameHas100Characters(String character) {
		String name = character.repeat(100);
		String file = InvokerFiles.example().replace("<name>Example Desk</name>", "<name>" + name + "</name>");

		assertThat(invokerOf(file).path("name").asString()).isEqualTo(name);
	}

	/** The format date does not limit a default value, so a text that is no date stays the text. */
	@Test
	void checkGivesTheJsonFormWithTheTextWhenAStringDefaultWithTheFormatDateIsNoDate() {
		String file = InvokerFiles.example()
			.replace("<field name=\"subject\" type=\"string\" required=\"true\"/>",
					"<field name=\"subject\" type=\"string\" format=\"date\" required=\"true\">soon</field>")
			.replace("      <request method=\"POST\" url=\"{url}/tickets\">",
					"      <request method=\"POST\" url=\"{url}/tickets\"><params>"
							+ "<param name=\"due\" in=\"query\" type=\"string\" format=\"date\">soon</param></params>");

		JsonNode request = invokerOf(file).at("/operations/1/request");

		assertThat(request.at("/schema/fields/0/value").asString()).as("the default value of the field")
			.isEqualTo("soon");
		assertThat(request.at("/params/0/value").asString()).as("the default value of the parameter")
			.isEqualTo("soon");
	}

	/** Names, IDs and statuses must differ on 1 level only: a child field and a parent field can have 1 name. */
	@Test
	void checkGivesTheJsonFormWhenTheSameNameIsOnTwoLevelsOrInTwoOperations() {
		String file = InvokerFiles.example()
			.replace("            <field name=\"id\" type=\"integer\" format=\"int64\"/>",
					"            <field name=\"id\" type=\"object\"><field name=\"id\" type=\"integer\"/></field>")
			.replace("      <request method=\"POST\" url=\"{url}/tickets\">",
					"      <request method=\"POST\" url=\"{url}/tickets\"><params><param name=\"ticketId\" in=\"query\"/></params>");

		JsonNode invoker = invokerOf(file);

		assertThat(invoker.at("/operations/0/responses/0/schema/fields/0/fields/0/name").asString()).isEqualTo("id");
		assertThat(invoker.at("/operations/1/request/params/0/name").asString()).isEqualTo("ticketId");
	}

	/** The check result as the check endpoint writes it. */
	private String resultOf(String file) {
		CheckResult result = check.check(file.getBytes(StandardCharsets.UTF_8));
		return JSON.writeValueAsString(InvokerCheckController.CheckResponse.of(result));
	}

	/** The JSON form in the check result of the file, which must be valid. */
	private JsonNode invokerOf(String file) {
		JsonNode result = EXACT.readTree(resultOf(file));
		assertThat(result.path("valid").asBoolean()).as("the field valid of the check result").isTrue();
		assertThat(result.has("errors")).as("the check result has the field errors").isFalse();
		assertThat(result.has("invoker")).as("the check result has the JSON form").isTrue();
		return result.get("invoker");
	}

	/** The check result of a valid file with the JSON form: no field {@code errors}. */
	private static String validResult(String jsonForm) {
		return "{ \"valid\": true, \"invoker\": " + jsonForm + " }";
	}

}
