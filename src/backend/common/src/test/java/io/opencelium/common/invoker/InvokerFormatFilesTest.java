package io.opencelium.common.invoker;

import java.io.IOException;
import java.io.InputStream;
import java.io.StringReader;
import java.lang.reflect.RecordComponent;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import javax.xml.XMLConstants;
import javax.xml.transform.stream.StreamSource;
import javax.xml.validation.Schema;
import javax.xml.validation.SchemaFactory;
import javax.xml.validation.Validator;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.xml.sax.SAXException;
import org.xml.sax.SAXParseException;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The repository holds the XSD file and the JSON schema of the invoker format, {@value #XSD_FILE} and
 * {@value #JSON_SCHEMA_FILE} in the package of the description. Each file is equal to the text that the description
 * gives, so a change of the description without a change of the file fails the build.
 * <p>
 * The XSD file is less strict than the check, because XSD 1.0 cannot give child elements in any order with a count:
 * the schema factory of the JDK reads it, the example file is valid against it, also with its child elements and
 * attributes in another order, and it refuses an unknown element and an unknown attribute.
 * <p>
 * The JSON schema has the dialect 2020-12. Its root refers to the definition of the element {@code invoker}, and
 * {@code $defs} has the definition of each element that becomes a JSON object, by the name of the element. The
 * operation in the element {@code authentication}, an authentication step, has its own definition, because its name is
 * optional: {@code authenticationOperation}, the name of its parent and its name. The response in the element
 * {@code tooManyRequests}, a refusal rule, has its own definition too. The invoker model has 1 record for each such
 * definition, and the components of the record are the properties of its definition: the JSON form and the JSON schema
 * thus have the same names. There are 2 exceptions. The read-only property {@code body} of a request and of a response
 * is the sample body that the check makes from the fields, which is not a part of the model. An authentication step and
 * an operation share 1 record, but only an operation has a pagination: the component {@code pagination} of the record
 * has no property in the definition {@code authenticationOperation}.
 * <p>
 * The element {@code pagination} is an optional child of an operation in the element {@code operations}. It has no
 * text and no child element. Its attribute {@code kind} is mandatory and has the fixed list of the paging kinds, its
 * attribute {@code items} is a mandatory text, and its other attributes are optional texts.
 */
class InvokerFormatFilesTest {

	private static final String XSD_FILE = "invoker-format-1.xsd";

	private static final String JSON_SCHEMA_FILE = "invoker-format-1.schema.json";

	private static final String DIALECT = "https://json-schema.org/draft/2020-12/schema";

	/**
	 * The definitions of the elements that become a JSON object. The list elements ({@code config},
	 * {@code authentication}, {@code tooManyRequests}, {@code operations}, {@code params}, {@code headers},
	 * {@code responses}, {@code tags}) become arrays, and the elements with only a text become texts. An
	 * authentication step is an operation with its own definition.
	 */
	private static final Set<String> OBJECT_ELEMENTS = Set.of("invoker", "item", "operation",
			"authenticationOperation", "request", "param", "header", "body", "field", "items", "response", "errorIf",
			"pagination", "tooManyRequestsResponse");

	/** The definition of an authentication step, whose record is the record of an operation. */
	private static final String AUTHENTICATION_STEP = "authenticationOperation";

	/** The 1 component of the record of an operation that an authentication step does not have. */
	private static final String PAGINATION = "pagination";

	/** The paging kinds, the fixed list of the attribute {@code kind} of a pagination. */
	private static final Set<String> PAGING_KINDS = Set.of("offset", "page", "cursor", "link");

	/** The attributes of a pagination: the paging kind, the page array, the 3 targets and the 3 other paths. */
	private static final Set<String> PAGINATION_ATTRIBUTES = Set.of("kind", "items", "param", "header", "field", "next",
			"total", "more");

	private static final String REFUSAL_RULE = "tooManyRequestsResponse";

	private static final String DEFINITION_REFERENCE = "#/$defs/";

	/** The example file: a valid invoker file with 2 operations. */
	private static final String EXAMPLE = """
			<invoker formatVersion="1">
			  <name>Example Desk</name>
			  <config>
			    <item name="url" access="public" required="true">https://desk.example.com</item>
			    <item name="apiKey" access="protected" required="true"/>
			  </config>
			  <operations test="getTicket">
			    <operation id="getTicket" name="Get a ticket">
			      <request method="GET" url="{url}/tickets/:ticketId">
			        <params>
			          <param name="ticketId" in="path" type="integer" format="int64">1</param>
			        </params>
			        <headers>
			          <header name="X-Api-Key">{apiKey}</header>
			        </headers>
			      </request>
			      <responses>
			        <response status="200">
			          <body contentType="application/json">
			            <field name="id" type="integer" format="int64"/>
			            <field name="labels" type="array"><items type="string"/></field>
			          </body>
			          <errorIf path="body.$.error" exists="true"/>
			          <errorIf contains="Invalid session"/>
			        </response>
			      </responses>
			    </operation>
			    <operation id="createTicket" name="Create a ticket">
			      <request method="POST" url="{url}/tickets">
			        <body contentType="application/json">
			          <field name="subject" type="string" required="true"/>
			          <field name="priority" type="integer">3</field>
			        </body>
			      </request>
			      <responses>
			        <response status="201"/>
			      </responses>
			    </operation>
			  </operations>
			</invoker>
			""";

	/** The example file with the child elements and the attributes of each element in another order. */
	private static final String REORDERED_EXAMPLE = """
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

	/**
	 * The example file with 2 authentication steps without a name: private items with a text, a step item with a
	 * lifetime, a computed item with {@code encode}, and an operation that uses a step item.
	 */
	private static final String AUTHENTICATION_EXAMPLE = """
			<invoker formatVersion="1">
			  <name>Example Token Desk</name>
			  <config>
			    <item name="url" access="public" required="true"/>
			    <item name="username" access="protected" required="true"/>
			    <item name="password" access="protected" required="true"/>
			    <item name="basicAuth" access="private" encode="base64">{username}:{password}</item>
			    <item name="sessionID" access="private">{#method-A.body.$.sessionID}</item>
			    <item name="group" access="private">{#method-A.body.$.admin}</item>
			    <item name="token" access="private" lifetime="3600">{#method-B.header.$.Authorization}</item>
			  </config>
			  <authentication>
			    <operation id="method-A">
			      <request method="POST" url="{url}/oauth2/token">
			        <headers><header name="Authorization">Basic {basicAuth}</header></headers>
			        <body contentType="application/x-www-form-urlencoded">
			          <field name="username">{username}</field>
			          <field name="password">{password}</field>
			        </body>
			      </request>
			      <responses><response status="200"/></responses>
			    </operation>
			    <operation id="method-B">
			      <request method="POST" url="{url}/oauth2/token">
			        <headers><header name="sessionID">{sessionID}</header></headers>
			        <body contentType="application/json"><field name="grant_type">{group}</field></body>
			      </request>
			      <responses><response status="200"><errorIf path="body.$.error" exists="true"/></response></responses>
			    </operation>
			  </authentication>
			  <operations test="getUsers">
			    <operation id="getUsers" name="Get users">
			      <request method="GET" url="{url}/users">
			        <headers><header name="Authorization">{token}</header></headers>
			      </request>
			      <responses><response status="200"/></responses>
			    </operation>
			  </operations>
			</invoker>
			""";

	/** A pagination of the paging kind {@code link}, which has no target. */
	private static final String LINK_PAGINATION = "<pagination kind=\"link\" next=\"header.$.link.next\""
			+ " items=\"body.$\"/>";

	/** The tag of the second operation of the example file, after which a test puts a pagination. */
	private static final String CREATE_TICKET_TAG = "<operation id=\"createTicket\" name=\"Create a ticket\">";

	private static final ObjectMapper JSON = new ObjectMapper();

	@Test
	void xsdIsTheXsdFileOfTheRepositoryWhenTheDescriptionGivesIt() throws IOException {
		assertEquals(repositoryFile(XSD_FILE), InvokerFormatFiles.xsd(InvokerFormat.version1()),
				"The XSD file of the repository differs from the description of the format.");
	}

	@Test
	void jsonSchemaIsTheJsonSchemaFileOfTheRepositoryWhenTheDescriptionGivesIt() throws IOException {
		assertEquals(repositoryFile(JSON_SCHEMA_FILE), InvokerFormatFiles.jsonSchema(InvokerFormat.version1()),
				"The JSON schema of the repository differs from the description of the format.");
	}

	@Test
	void xsdFileAcceptsTheExampleFileWhenTheSchemaFactoryOfTheJdkReadsIt() throws Exception {
		Validator validator = validator(repositoryFile(XSD_FILE));

		assertDoesNotThrow(() -> validator.validate(new StreamSource(new StringReader(EXAMPLE))));
	}

	@Test
	void xsdFileAcceptsTheExampleFileWhenItsChildElementsAndAttributesAreInAnotherOrder() throws Exception {
		Validator validator = validator(repositoryFile(XSD_FILE));

		assertDoesNotThrow(() -> validator.validate(new StreamSource(new StringReader(REORDERED_EXAMPLE))));
	}

	@Test
	void xsdFileAcceptsTheFileWhenItHasAuthenticationStepsWithoutANameAndItemsWithEncodeAndLifetime()
			throws Exception {
		Validator validator = validator(repositoryFile(XSD_FILE));

		assertDoesNotThrow(() -> validator.validate(new StreamSource(new StringReader(AUTHENTICATION_EXAMPLE))));
	}

	/** Each attribute of a pagination, the 3 targets too: the XSD file does not give the rules of a paging kind. */
	@Test
	void xsdFileAcceptsTheFileWhenAnOperationOfTheOperationsHasAPagination() throws Exception {
		Validator validator = validator(repositoryFile(XSD_FILE));
		String file = EXAMPLE.replace(CREATE_TICKET_TAG, CREATE_TICKET_TAG
				+ "<pagination kind=\"cursor\" param=\"cursor\" header=\"x-cursor\" field=\"variables.after\""
				+ " next=\"body.$.next\" items=\"body.$.issues\" total=\"body.$.total\" more=\"body.$.more\"/>");

		assertDoesNotThrow(() -> validator.validate(new StreamSource(new StringReader(file))));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("filesWithAPaginationAtAnIncorrectPlace")
	void xsdFileRefusesTheFileWhenAnAuthenticationStepHasAPaginationOrAnOperationHasTwo(String form, String file)
			throws Exception {
		Validator validator = validator(repositoryFile(XSD_FILE));

		assertThrows(SAXParseException.class, () -> validator.validate(new StreamSource(new StringReader(file))));
	}

	static Stream<Arguments> filesWithAPaginationAtAnIncorrectPlace() {
		String step = "<operation id=\"method-A\">";
		return Stream.of(
				arguments("a pagination in an authentication step",
						AUTHENTICATION_EXAMPLE.replace(step, step + LINK_PAGINATION)),
				arguments("2 paginations in 1 operation",
						EXAMPLE.replace(CREATE_TICKET_TAG, CREATE_TICKET_TAG + LINK_PAGINATION + LINK_PAGINATION)));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("filesWithAnIncorrectPagingKindOrWithoutAMandatoryAttribute")
	void xsdFileRefusesTheFileWhenThePagingKindIsUnknownOrThePaginationHasNoKindOrNoItems(String form, String file)
			throws Exception {
		Validator validator = validator(repositoryFile(XSD_FILE));

		assertThrows(SAXParseException.class, () -> validator.validate(new StreamSource(new StringReader(file))));
	}

	static Stream<Arguments> filesWithAnIncorrectPagingKindOrWithoutAMandatoryAttribute() {
		return Stream.of(
				arguments("an unknown paging kind", EXAMPLE.replace(CREATE_TICKET_TAG,
						CREATE_TICKET_TAG + LINK_PAGINATION.replace("kind=\"link\"", "kind=\"scroll\""))),
				arguments("a pagination without a paging kind", EXAMPLE.replace(CREATE_TICKET_TAG,
						CREATE_TICKET_TAG + LINK_PAGINATION.replace("kind=\"link\" ", ""))),
				arguments("a pagination without items", EXAMPLE.replace(CREATE_TICKET_TAG,
						CREATE_TICKET_TAG + LINK_PAGINATION.replace(" items=\"body.$\"", ""))));
	}

	@ParameterizedTest
	@ValueSource(ints = { 1, 10 })
	void xsdFileAcceptsTheFileWhenItHas1To10RefusalRules(int rules) throws Exception {
		Validator validator = validator(repositoryFile(XSD_FILE));
		String withAText = withRefusalRules("<response status=\"200\" contains=\"THROTTLED\"/>".repeat(rules));
		String withoutAText = withRefusalRules("<response status=\"503\"/>".repeat(rules));

		assertDoesNotThrow(() -> validator.validate(new StreamSource(new StringReader(withAText))));
		assertDoesNotThrow(() -> validator.validate(new StreamSource(new StringReader(withoutAText))));
	}

	/** The first file shows that only the number of the rules or the missing status makes the other file incorrect. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("incorrectRefusalRules")
	void xsdFileRefusesTheFileWhenItHasNoOr11RefusalRulesOrARuleWithoutAStatus(String form, String rules)
			throws Exception {
		Validator validator = validator(repositoryFile(XSD_FILE));
		String correct = withRefusalRules("<response status=\"503\"/>");
		String incorrect = withRefusalRules(rules);
		assertDoesNotThrow(() -> validator.validate(new StreamSource(new StringReader(correct))));

		assertThrows(SAXParseException.class, () -> validator.validate(new StreamSource(new StringReader(incorrect))));
	}

	static Stream<Arguments> incorrectRefusalRules() {
		return Stream.of(arguments("no rule", ""), arguments("11 rules", "<response status=\"503\"/>".repeat(11)),
				arguments("a rule without a status", "<response contains=\"THROTTLED\"/>"));
	}

	private static String withRefusalRules(String rules) {
		return EXAMPLE.replace("<operations test=\"getTicket\">",
				"<tooManyRequests>" + rules + "</tooManyRequests><operations test=\"getTicket\">");
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("filesWithAnUnknownPart")
	void xsdFileRefusesTheFileWhenItHasAnUnknownElementOrAttribute(String form, String file) throws Exception {
		Validator validator = validator(repositoryFile(XSD_FILE));

		assertThrows(SAXParseException.class, () -> validator.validate(new StreamSource(new StringReader(file))));
	}

	static Stream<Arguments> filesWithAnUnknownPart() {
		return Stream.of(
				arguments("an unknown element",
						EXAMPLE.replace("  <name>Example Desk</name>", "  <name>Example Desk</name><summary>A desk</summary>")),
				arguments("an unknown attribute",
						EXAMPLE.replace("<invoker formatVersion=\"1\">", "<invoker formatVersion=\"1\" color=\"blue\">")));
	}

	@Test
	void jsonSchemaFileHasTheDialect202012AndTheInvokerAsItsRoot() throws IOException {
		JsonNode schema = JSON.readTree(repositoryFile(JSON_SCHEMA_FILE));

		assertEquals(DIALECT, schema.path("$schema").asText(), "the dialect");
		assertEquals("#/$defs/invoker", schema.path("$ref").asText(), "the root");
	}

	/** The mandatory elements and attributes of an invoker and of an operation, with the names of the JSON form. */
	@Test
	void jsonSchemaFileRequiresTheMandatoryFieldsOfAnInvokerAndOfAnOperation() throws IOException {
		JsonNode definitions = JSON.readTree(repositoryFile(JSON_SCHEMA_FILE)).path("$defs");

		assertEquals(Set.of("formatVersion", "name", "config", "operations"),
				texts(definitions.path("invoker").path("required")), "the required fields of an invoker");
		assertEquals(Set.of("id", "name", "request", "responses"),
				texts(definitions.path("operation").path("required")), "the required fields of an operation");
	}

	/**
	 * The invoker has the optional array {@code authentication} with 1 or more authentication steps. A step has each
	 * property of an operation except the pagination, and only its name is optional.
	 */
	@Test
	void jsonSchemaFileGivesTheAuthenticationAsAnArrayOfOperationsWithAnOptionalName() throws IOException {
		JsonNode definitions = JSON.readTree(repositoryFile(JSON_SCHEMA_FILE)).path("$defs");
		JsonNode authentication = definitions.path("invoker").path("properties").path("authentication");
		String reference = authentication.path("items").path("$ref").asText();

		assertEquals("array", authentication.path("type").asText(), "the type of the authentication");
		assertEquals(1, authentication.path("minItems").asInt(), "the smallest number of authentication steps");
		assertTrue(reference.startsWith(DEFINITION_REFERENCE), "the reference of a step: " + reference);
		JsonNode step = definitions.path(reference.substring(DEFINITION_REFERENCE.length()));
		assertEquals(Set.of("id", "request", "responses"), texts(step.path("required")),
				"the required fields of an authentication step");
		Set<String> operationProperties = namesOf(definitions.path("operation").path("properties").fieldNames());
		operationProperties.remove(PAGINATION);
		assertEquals(operationProperties, namesOf(step.path("properties").fieldNames()),
				"the properties of an authentication step");
	}

	/** An operation has 0 or 1 pagination, as an object; an authentication step has none. */
	@Test
	void jsonSchemaFileGivesAnOperationAnOptionalPaginationAndAnAuthenticationStepNone() throws IOException {
		JsonNode definitions = JSON.readTree(repositoryFile(JSON_SCHEMA_FILE)).path("$defs");
		JsonNode operation = definitions.path("operation");

		assertEquals(DEFINITION_REFERENCE + PAGINATION,
				operation.path("properties").path(PAGINATION).path("$ref").asText(),
				"the pagination of an operation");
		assertFalse(texts(operation.path("required")).contains(PAGINATION),
				"the pagination of an operation is optional");
		assertTrue(definitions.path(AUTHENTICATION_STEP).path("properties").path(PAGINATION).isMissingNode(),
				"an authentication step has no pagination");
	}

	/** Only {@code kind} and {@code items} are mandatory; the rules of each paging kind are not in the schema. */
	@Test
	void jsonSchemaFileGivesThePagingKindAsAFixedListAndTheItemsAsAMandatoryText() throws IOException {
		JsonNode pagination = JSON.readTree(repositoryFile(JSON_SCHEMA_FILE)).path("$defs").path(PAGINATION);
		JsonNode properties = pagination.path("properties");

		assertEquals("object", pagination.path("type").asText(), "the type of a pagination");
		assertEquals(PAGINATION_ATTRIBUTES, namesOf(properties.fieldNames()), "the properties of a pagination");
		assertEquals(Set.of("kind", "items"), texts(pagination.path("required")),
				"the required fields of a pagination");
		assertEquals(PAGING_KINDS, texts(properties.path("kind").path("enum")), "the paging kinds");
		for (String attribute : PAGINATION_ATTRIBUTES) {
			assertEquals("string", properties.path(attribute).path("type").asText(), "the type of " + attribute);
		}
		assertFalse(pagination.path("additionalProperties").asBoolean(true), "a pagination permits other properties");
	}

	/** The permitted status codes and the length of the text are not in the schema. */
	@Test
	void jsonSchemaFileGivesTheRefusalRulesAsAnOptionalArrayOf1To10ObjectsWithAMandatoryStatus() throws IOException {
		JsonNode definitions = JSON.readTree(repositoryFile(JSON_SCHEMA_FILE)).path("$defs");
		JsonNode invoker = definitions.path("invoker");
		JsonNode rules = invoker.path("properties").path("tooManyRequests");
		JsonNode rule = definitions.path(REFUSAL_RULE);

		assertEquals("array", rules.path("type").asText(), "the type of the refusal rules");
		assertEquals(DEFINITION_REFERENCE + REFUSAL_RULE, rules.path("items").path("$ref").asText(), "the reference");
		assertEquals(1, rules.path("minItems").asInt(), "the smallest number of refusal rules");
		assertEquals(10, rules.path("maxItems").asInt(), "the largest number of refusal rules");
		assertFalse(texts(invoker.path("required")).contains("tooManyRequests"), "the refusal rules are optional");
		assertEquals("object", rule.path("type").asText(), "the type of a refusal rule");
		assertEquals(Set.of("status", "contains"), namesOf(rule.path("properties").fieldNames()),
				"the properties of a refusal rule");
		assertEquals(Set.of("status"), texts(rule.path("required")), "the required fields of a refusal rule");
		for (String property : Set.of("status", "contains")) {
			assertEquals("string", rule.path("properties").path(property).path("type").asText(),
					"the type of " + property);
		}
		assertFalse(rule.path("additionalProperties").asBoolean(true), "a refusal rule permits other properties");
	}

	/** {@code encode} has the fixed list {@code base64}; {@code lifetime} is a number of seconds or a step reference. */
	@Test
	void jsonSchemaFileGivesTheEncodeOfAnItemAsBase64AndItsLifetimeAsAnIntegerOrAString() throws IOException {
		JsonNode item = JSON.readTree(repositoryFile(JSON_SCHEMA_FILE)).path("$defs").path("item").path("properties");

		assertEquals("string", item.path("encode").path("type").asText(), "the type of encode");
		assertEquals(Set.of("base64"), texts(item.path("encode").path("enum")), "the fixed list of encode");
		assertEquals(Set.of("integer", "string"), texts(item.path("lifetime").path("type")), "the types of lifetime");
	}

	/** A client reads the sample body and never sends it; no other property is read-only. */
	@Test
	void jsonSchemaFileMarksOnlyTheSampleBodyOfARequestAndOfAResponseAsReadOnly() throws IOException {
		JsonNode definitions = JSON.readTree(repositoryFile(JSON_SCHEMA_FILE)).path("$defs");

		assertEquals(Set.of("request.body", "response.body"), readOnlyProperties(definitions),
				"the read-only properties, as definition.property");
	}

	@Test
	void modelsHaveARecordForEachElementThatBecomesAJsonObject() {
		assertEquals(new TreeSet<>(OBJECT_ELEMENTS), new TreeSet<>(InvokerFormat.version1().models().keySet()));
	}

	/**
	 * The read-only properties are left out: only the check writes them, and the model does not hold them. The
	 * component {@code pagination} of the record of an authentication step is left out too: only an operation has a
	 * pagination.
	 */
	@Test
	void modelsHaveOneComponentForEachPropertyOfTheDefinitionOfTheirElementInTheJsonSchema() throws IOException {
		InvokerFormat format = InvokerFormat.version1();
		JsonNode definitions = JSON.readTree(InvokerFormatFiles.jsonSchema(format)).path("$defs");

		for (Map.Entry<String, Class<? extends Record>> model : format.models().entrySet()) {
			JsonNode definition = definitions.path(model.getKey());
			assertTrue(definition.isObject(), "The JSON schema has no definition of the element " + model.getKey() + ".");
			Set<String> components = new TreeSet<>(componentsOf(model.getValue()));
			if (AUTHENTICATION_STEP.equals(model.getKey())) {
				components.remove(PAGINATION);
			}
			assertEquals(new TreeSet<>(writableProperties(definition)), components,
					"the properties of the element " + model.getKey() + " and the components of the record "
							+ model.getValue().getSimpleName());
		}
	}

	@Test
	void modelsHaveARecordForEachObjectDefinitionOfTheJsonSchema() throws IOException {
		InvokerFormat format = InvokerFormat.version1();
		JsonNode definitions = JSON.readTree(InvokerFormatFiles.jsonSchema(format)).path("$defs");

		Set<String> objects = new TreeSet<>();
		definitions.fieldNames().forEachRemaining(name -> {
			if ("object".equals(definitions.path(name).path("type").asText())) {
				objects.add(name);
			}
		});

		assertEquals(objects, new TreeSet<>(format.models().keySet()));
	}

	/** The file from the classpath, where the build copies the resources of the package of the description. */
	private static String repositoryFile(String name) throws IOException {
		try (InputStream file = InvokerFormatFilesTest.class.getResourceAsStream(name)) {
			assertNotNull(file, "The repository has no file " + name + " in the package of the description.");
			return new String(file.readAllBytes(), StandardCharsets.UTF_8);
		}
	}

	/** A validator of the XSD file that reads no external document type definition and no external schema. */
	private static Validator validator(String xsd) throws SAXException {
		SchemaFactory factory = SchemaFactory.newInstance(XMLConstants.W3C_XML_SCHEMA_NS_URI);
		factory.setProperty(XMLConstants.ACCESS_EXTERNAL_DTD, "");
		factory.setProperty(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
		Schema schema = factory.newSchema(new StreamSource(new StringReader(xsd)));
		Validator validator = schema.newValidator();
		validator.setProperty(XMLConstants.ACCESS_EXTERNAL_DTD, "");
		validator.setProperty(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
		return validator;
	}

	private static Set<String> texts(JsonNode array) {
		Set<String> texts = new HashSet<>();
		array.forEach(item -> texts.add(item.asText()));
		return texts;
	}

	/** @return the names of the properties of the definition that are not read-only */
	private static Set<String> writableProperties(JsonNode definition) {
		JsonNode properties = definition.path("properties");
		Set<String> names = new HashSet<>(namesOf(properties.fieldNames()));
		names.removeIf(name -> properties.path(name).path("readOnly").asBoolean(false));
		return names;
	}

	/** @return each read-only property of the definitions, as the name of the definition, a dot and its name */
	private static Set<String> readOnlyProperties(JsonNode definitions) {
		Set<String> readOnly = new HashSet<>();
		definitions.fieldNames().forEachRemaining(definition -> {
			JsonNode properties = definitions.path(definition).path("properties");
			properties.fieldNames().forEachRemaining(property -> {
				if (properties.path(property).path("readOnly").asBoolean(false)) {
					readOnly.add(definition + "." + property);
				}
			});
		});
		return readOnly;
	}

	private static Set<String> namesOf(Iterator<String> names) {
		Set<String> texts = new HashSet<>();
		names.forEachRemaining(texts::add);
		return texts;
	}

	private static Set<String> componentsOf(Class<? extends Record> model) {
		return Arrays.stream(model.getRecordComponents()).map(RecordComponent::getName).collect(Collectors.toSet());
	}

}
