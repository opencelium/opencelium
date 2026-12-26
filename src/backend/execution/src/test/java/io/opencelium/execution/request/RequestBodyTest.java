package io.opencelium.execution.request;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.UnaryOperator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

import io.opencelium.common.invoker.Body;
import io.opencelium.common.invoker.Field;
import io.opencelium.common.invoker.Items;
import io.opencelium.common.invoker.PlaceholderText;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The body of a request of each body kind of the invoker format, from the fields of the body and their default values.
 * The media type of the body gives the kind: JSON for {@code application/json} and each {@code +json} type, XML for
 * {@code application/xml}, {@code text/xml} and each {@code +xml} type, form for
 * {@code application/x-www-form-urlencoded}, multipart for {@code multipart/form-data}, and text or binary for each
 * other media type. A body with an incorrect media type gives no body. The media type of the body is the content type,
 * and a multipart body adds its boundary. Each placeholder of a default value takes the value of its item, and an
 * incorrect placeholder gives an {@link IllegalArgumentException} whose message holds no part of the text.
 * <p>
 * <b>JSON.</b> A body of the type {@code object}, the default, is a JSON object, and a body of the type {@code array}
 * is a JSON array, also without elements. A scalar field with a default value gives it in its JSON type, and a default
 * value of an integer, a number or a boolean that is 1 placeholder gives the replaced text in the type of the field
 * when the text has that type, else the text. A scalar field without a default value is not in the body. An object is
 * in the body when it is required or when a child field gives a value, at each depth. The elements of an array are its
 * indexed fields in the order of their indexes, a scalar indexed field without a default value as null, and then 1
 * element from its {@code items} when the {@code items} is an object or an array that gives a value. An array without
 * elements is in the body only when it is required. A GraphQL body is a JSON body, and its top-level field
 * {@code query} holds the query text as it is, without placeholders.
 * <p>
 * <b>XML.</b> The 1 top-level field is the root element. A child field gives a child element in the order of the file,
 * a field {@code @name} an attribute, {@code @xmlns:prefix} a namespace declaration, and {@code #text} the text of the
 * element. The elements follow the rules of JSON for a value, and an array gives 1 element for each indexed field,
 * with the name of that indexed field. The texts and the attribute values are escaped, and the document starts with an
 * XML declaration with the version 1.0 and the encoding UTF-8.
 * <p>
 * <b>Form and multipart.</b> Each top-level scalar field with a default value gives 1 pair or 1 part, in the order of
 * the file. A pair has the name and the value, each URL-encoded in UTF-8, and the pairs have {@code &} between them. A
 * part has {@code Content-Disposition: form-data} with the name, and a field with the format {@code binary} gives a
 * file part with the field name as the file name and the content type {@code application/octet-stream}. An object or an
 * array is not part of a form or multipart body.
 * <p>
 * <b>Text or binary.</b> The body has no fields, so it is an empty text with the media type of the body.
 * <p>
 * The items of the tests are {@code team}, {@code limit}, {@code ratio}, {@code flag}, {@code word} and the protected
 * {@code apiKey}; an item without a value gives an empty text.
 */
class RequestBodyTest {

	private static final String JSON_TYPE = "application/json";

	private static final String XML_TYPE = "application/xml";

	private static final String FORM_TYPE = "application/x-www-form-urlencoded";

	private static final String MULTIPART_TYPE = "multipart/form-data";

	private static final String BOUNDARY_START = MULTIPART_TYPE + "; boundary=";

	/** A value of the protected item that occurs in no other place. */
	private static final String API_KEY = "Key-" + UUID.randomUUID();

	private static final Map<String, String> ITEM_VALUES = Map.of("team", "blue", "limit", "50", "ratio", "0.5", "flag",
			"true", "word", "fifty", "apiKey", API_KEY);

	/** Gives a text of the invoker with the value of each placeholder. */
	private static final UnaryOperator<String> FILL = text -> PlaceholderText.replacePlaceholders(text,
			name -> ITEM_VALUES.getOrDefault(name, ""));

	private static final ObjectMapper JSON = new ObjectMapper();

	private static final Pattern NAME = Pattern.compile("(?:^|;)\\s*name=\"([^\"]*)\"");

	private static final Pattern FILE_NAME = Pattern.compile("(?:^|;)\\s*filename=\"([^\"]*)\"");

	/** {@code note} has no default value, so the body does not have it. A field without a type is a text. */
	@Test
	void ofGivesAJsonObjectWithEachScalarFieldWithADefaultValueInItsJsonTypeWhenTheBodyIsJson() {
		Body body = jsonBody(scalar("subject", "string", "Status of {team}"),
				scalar("priority", "integer", new BigDecimal("3")), scalar("ratio", "number", new BigDecimal("0.25")),
				scalar("notify", "boolean", Boolean.TRUE), scalar("plain", null, "as it is"),
				scalar("note", "string", null));

		RequestBody request = of(body);

		assertAll(() -> assertEquals(JSON_TYPE, request.contentType()),
				() -> assertEquals(json("""
						{"subject": "Status of blue", "priority": 3, "ratio": 0.25, "notify": true, "plain": "as it is"}"""),
						json(request.text())));
	}

	/** {@code word} gives {@code fifty} and {@code ratio} gives {@code 0.5}, which are no integer and no boolean. */
	@Test
	void ofGivesTheReplacedTextInTheTypeOfTheFieldOrAsTextWhenADefaultValueOfAScalarTypeIsOnePlaceholder() {
		Body body = jsonBody(scalar("limit", "integer", "{limit}"), scalar("ratio", "number", "{ratio}"),
				scalar("flag", "boolean", "{flag}"), scalar("count", "integer", "{word}"),
				scalar("whole", "integer", "{ratio}"), scalar("enabled", "boolean", "{word}"));

		assertEquals(json("""
				{"limit": 50, "ratio": 0.5, "flag": true, "count": "fifty", "whole": "0.5", "enabled": "fifty"}"""),
				json(of(body).text()));
	}

	/**
	 * {@code geo} and {@code meta} have no child value and are not required, so the body does not have them; the
	 * required {@code options} has no child value and is an empty object.
	 */
	@Test
	void ofGivesEachObjectWithAChildValueAtEachDepthAndEachRequiredObjectWhenTheBodyIsJson() {
		Body body = jsonBody(
				object("customer", false, scalar("name", "string", "Blue Desk"),
						object("address", false, scalar("city", "string", "Berlin"),
								object("geo", false, scalar("lat", "number", null)))),
				object("meta", false, scalar("note", "string", null)),
				object("options", true, scalar("flag", "boolean", null)),
				object("level1", false, object("level2", false, object("level3", false, scalar("deep", "string", "x")))));

		assertEquals(json("""
				{"customer": {"name": "Blue Desk", "address": {"city": "Berlin"}}, "options": {},
				 "level1": {"level2": {"level3": {"deep": "x"}}}}"""), json(of(body).text()));
	}

	/** The file gives the indexed fields out of order, and the indexed field 2 has no default value. */
	@Test
	void ofGivesTheIndexedFieldsInIndexOrderAndThenOneElementOfTheItemsWhenAFieldIsAnArray() {
		Body body = jsonBody(array("tags", false, items("object", scalar("label", "string", "{team}")),
				indexed(2, "string", null), indexed(0, "string", "first"),
				indexedObject(1, scalar("code", "integer", new BigDecimal("7")))));

		assertEquals(json("{\"tags\": [\"first\", {\"code\": 7}, null, {\"label\": \"blue\"}]}"),
				json(of(body).text()));
	}

	/**
	 * {@code empty} has a scalar {@code items} and {@code unset} an object {@code items} without a value, so both have no
	 * element and are not in the body. The required {@code needed} is an empty array, and the {@code items} of
	 * {@code matrix} is an array whose object gives a value.
	 */
	@Test
	void ofGivesAnArrayWhenItHasAnElementOrIsRequiredWhenTheBodyIsJson() {
		Body body = jsonBody(array("empty", false, items("string")),
				array("unset", false, items("object", scalar("label", "string", null))),
				array("needed", true, items("string")),
				array("matrix", false, new Items("array", null, null, null, items("object", scalar("x", "string", "1")))));

		assertEquals(json("{\"needed\": [], \"matrix\": [[{\"x\": \"1\"}]]}"), json(of(body).text()));
	}

	/**
	 * The indexed fields of {@code tags} give no value, so the array has no child value and is not in the body, and the
	 * object {@code meta} around it has no child value either. In {@code codes}, the second indexed field gives a value,
	 * so the array is in the body, and the first indexed field keeps its position as null.
	 */
	@Test
	void ofGivesNoArrayAndNoObjectAroundItWhenTheArrayIsNotRequiredAndItsIndexedFieldsGiveNoValue() {
		Body body = jsonBody(object("meta", false, array("tags", false, items("string"), indexed(0, "string", null),
				indexedObject(1, scalar("label", "string", null)))),
				array("codes", false, items("string"), indexed(0, "string", null), indexed(1, "string", "B")));

		assertEquals(json("{\"codes\": [null, \"B\"]}"), json(of(body).text()));
	}

	@Test
	void ofGivesAJsonArrayWithTheIndexedFieldsAndTheItemsWhenTheTypeOfTheBodyIsArray() {
		Body body = new Body(JSON_TYPE, "array", null, List.of(indexed(0, "string", "first")),
				items("object", scalar("id", "integer", new BigDecimal("1"))));

		assertEquals(json("[\"first\", {\"id\": 1}]"), json(of(body).text()));
	}

	@Test
	void ofGivesAnEmptyJsonArrayWhenTheTypeOfTheBodyIsArrayAndItHasNoElement() {
		Body body = new Body(JSON_TYPE, "array", null, List.of(), items("string"));

		assertEquals(json("[]"), json(of(body).text()));
	}

	/** The braces of the query would be incorrect placeholders. */
	@Test
	void ofGivesTheQueryTextAsItIsAndTheVariablesWithTheirValuesWhenTheBodyIsGraphql() {
		String query = "query { status(team: $team) { state } }";
		Body body = new Body(JSON_TYPE, null, Boolean.TRUE,
				List.of(scalar("query", "string", query), object("variables", false, scalar("team", "string", "{team}"))),
				null);

		RequestBody request = of(body);

		assertAll(() -> assertEquals(JSON_TYPE, request.contentType()),
				() -> assertEquals(json("{\"query\": \"" + query + "\", \"variables\": {\"team\": \"blue\"}}"),
						json(request.text())));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { JSON_TYPE, "application/json; charset=utf-8", "application/vnd.desk+json",
			"Application/JSON" })
	void ofGivesAJsonBodyWithTheMediaTypeOfTheBodyWhenTheMediaTypeIsAJsonType(String mediaType) {
		Body body = new Body(mediaType, null, null, List.of(scalar("team", "string", "{team}")), null);

		RequestBody request = of(body);

		assertAll(() -> assertEquals(mediaType, request.contentType()),
				() -> assertEquals(json("{\"team\": \"blue\"}"), json(request.text())));
	}

	/**
	 * {@code empty} has no default value, and {@code meta} has no child value and is not required, so the document has
	 * neither. The required {@code flags} has no child value and is an empty element. The array {@code d:line} gives 1
	 * element for each indexed field, with the name of the indexed field: {@code d:line} and {@code d:closing}. Its
	 * scalar {@code items} gives none.
	 */
	@Test
	void ofGivesTheRootElementWithItsAttributesItsNamespaceAndItsChildElementsInFileOrderWhenTheBodyIsXml() {
		Body body = xmlBody(object("d:ticket", true, scalar("@xmlns:d", "string", "urn:example:desk"),
				scalar("@id", "integer", new BigDecimal("7")), scalar("d:subject", "string", "Status of {team}"),
				object("note", false, scalar("@lang", "string", "en"), scalar("#text", "string", "Check the desk")),
				scalar("empty", "string", null), object("meta", false, scalar("owner", "string", null)),
				object("flags", true, scalar("urgent", "boolean", null)),
				array("d:line", false, items("string"), namedIndexed("d:line", 0, "string", "first"),
						namedIndexedObject("d:closing", 1, scalar("@n", "integer", new BigDecimal("2")),
								scalar("#text", "string", "second")))));

		RequestBody request = of(body);

		assertEquals(XML_TYPE, request.contentType());
		Element root = xml(request.text()).getDocumentElement();
		List<Element> children = childElementsOf(root);
		assertAll(() -> assertEquals("d:ticket", root.getTagName()),
				() -> assertEquals("urn:example:desk", root.getNamespaceURI()),
				() -> assertEquals("7", root.getAttribute("id")),
				() -> assertEquals(List.of("d:subject", "note", "flags", "d:line", "d:closing"),
						children.stream().map(Element::getTagName).toList()),
				() -> assertEquals("urn:example:desk", children.get(0).getNamespaceURI()),
				() -> assertEquals("Status of blue", children.get(0).getTextContent()),
				() -> assertEquals("en", children.get(1).getAttribute("lang")),
				() -> assertEquals("Check the desk", children.get(1).getTextContent()),
				() -> assertEquals(List.of(), childElementsOf(children.get(2))),
				() -> assertEquals("", children.get(2).getTextContent()),
				() -> assertEquals("first", children.get(3).getTextContent()),
				() -> assertEquals("2", children.get(4).getAttribute("n")),
				() -> assertEquals("second", children.get(4).getTextContent()));
	}

	@Test
	void ofGivesAnEmptyRootElementWhenTheRootElementIsAScalarWithoutADefaultValue() {
		Document document = xml(of(xmlBody(scalar("status", "string", null))).text());

		Element root = document.getDocumentElement();
		assertAll(() -> assertEquals("status", root.getTagName()),
				() -> assertEquals("", root.getTextContent()),
				() -> assertEquals(List.of(), childElementsOf(root)));
	}

	@Test
	void ofGivesAnXmlDeclarationWithTheVersion10AndTheEncodingUtf8WhenTheBodyIsXml() {
		RequestBody request = of(xmlBody(object("status", true, scalar("team", "string", "{team}"))));

		Document document = xml(request.text());

		assertAll(() -> assertTrue(request.text().startsWith("<?xml"), "an XML declaration at the start"),
				() -> assertEquals("1.0", document.getXmlVersion()),
				() -> assertTrue("UTF-8".equalsIgnoreCase(document.getXmlEncoding()),
						"the encoding UTF-8 in the declaration: " + document.getXmlEncoding()));
	}

	/** Without the escapes, the texts would close the element and add the element {@code injected}. */
	@Test
	void ofGivesTheTextsAndTheAttributeValuesEscapedWhenTheyHoldTheCharactersOfXml() {
		String attribute = "Q&A \"1\" 'x' <y>";
		String text = "a < b & c > d </note><injected/>";
		Body body = xmlBody(object("note", true, scalar("@title", "string", attribute), scalar("#text", "string", text)));

		RequestBody request = of(body);

		Element root = xml(request.text()).getDocumentElement();
		assertAll(() -> assertEquals(attribute, root.getAttribute("title")),
				() -> assertEquals(text, root.getTextContent()),
				() -> assertEquals(List.of(), childElementsOf(root)),
				() -> assertFalse(request.text().contains("<injected/>"), "the text without escapes"));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { XML_TYPE, "text/xml", "application/soap+xml; charset=utf-8" })
	void ofGivesAnXmlBodyWithTheMediaTypeOfTheBodyWhenTheMediaTypeIsAnXmlType(String mediaType) {
		Body body = new Body(mediaType, null, null,
				List.of(object("status", true, scalar("team", "string", "{team}"))), null);

		RequestBody request = of(body);

		Element root = xml(request.text()).getDocumentElement();
		List<Element> children = childElementsOf(root);
		assertAll(() -> assertEquals(mediaType, request.contentType()),
				() -> assertEquals("status", root.getTagName()),
				() -> assertEquals(List.of("team"), children.stream().map(Element::getTagName).toList()),
				() -> assertEquals("blue", children.get(0).getTextContent()));
	}

	/**
	 * {@code missing} has no default value, and {@code nested} and {@code list} are an object and an array, so the body
	 * has none of them. The {@code &} and the {@code =} of {@code note} stay in its value.
	 */
	@Test
	void ofGivesTheUrlEncodedPairsOfEachTopLevelScalarFieldWithADefaultValueInFileOrderWhenTheBodyIsAForm() {
		Body body = new Body(FORM_TYPE, null, null,
				List.of(scalar("team", "string", "{team}"), scalar("note", "string", "a b&c=d"),
						scalar("city", "string", "Zürich"), scalar("missing", "string", null),
						scalar("limit", "integer", new BigDecimal("50")), object("nested", true, scalar("x", "string", "1")),
						array("list", true, items("string"), indexed(0, "string", "y")),
						scalar("enabled", "boolean", Boolean.TRUE)),
				null);

		RequestBody request = of(body);

		assertAll(() -> assertEquals(FORM_TYPE, request.contentType()),
				() -> assertEquals(List.of("team=blue", "note=a b&c=d", "city=Zürich", "limit=50", "enabled=true"),
						decodedPairsOf(request.text())));
	}

	/**
	 * {@code skipped} has no default value and {@code nested} is an object, so the body has no part for them. The
	 * binary {@code report} is a file part.
	 */
	@Test
	void ofGivesOnePartForEachTopLevelScalarFieldWithADefaultValueAndAFilePartForABinaryFieldWhenTheBodyIsMultipart() {
		Body body = new Body(MULTIPART_TYPE, null, null,
				List.of(scalar("comment", "string", "Status of {team}"), scalar("count", "integer", new BigDecimal("3")),
						scalar("skipped", "string", null),
						new Field("report", null, "string", "binary", false, null, null, null, "first line\nsecond line"),
						object("nested", true, scalar("x", "string", "1"))),
				null);

		RequestBody request = of(body);

		assertTrue(request.contentType().startsWith(BOUNDARY_START), "the content type " + request.contentType());
		List<Part> parts = partsOf(request);
		assertAll(() -> assertEquals(List.of("comment", "count", "report"), parts.stream().map(Part::name).toList()),
				() -> assertEquals("Status of blue", parts.get(0).value()),
				() -> assertNull(parts.get(0).fileName(), "a file name of a text part"),
				() -> assertEquals("3", parts.get(1).value()),
				() -> assertEquals("first line\nsecond line", parts.get(2).value()),
				() -> assertEquals("report", parts.get(2).fileName()),
				() -> assertEquals("application/octet-stream", parts.get(2).headers().get("Content-Type")));
	}

	/** A boundary of the file would be a second parameter {@code boundary}, and a server could read the wrong one. */
	@Test
	void ofGivesOneBoundaryParameterWhenTheMediaTypeOfAMultipartBodyHasABoundaryAndAnotherParameter() {
		Body body = new Body(MULTIPART_TYPE + "; boundary=fixed; charset=utf-8", null, null,
				List.of(scalar("comment", "string", "Status of {team}")), null);

		RequestBody request = of(body);

		assertAll(() -> assertTrue(request.contentType().startsWith(BOUNDARY_START), request.contentType()),
				() -> assertEquals(1, request.contentType().split("boundary=", -1).length - 1, request.contentType()),
				() -> assertFalse(request.contentType().contains("fixed"), request.contentType()),
				() -> assertEquals(List.of("comment"), partsOf(request).stream().map(Part::name).toList()));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "text/plain", "text/csv; charset=utf-8", "application/octet-stream", "image/png" })
	void ofGivesAnEmptyTextWithTheMediaTypeOfTheBodyWhenTheBodyIsTextOrBinary(String mediaType) {
		RequestBody request = of(new Body(mediaType, null, null, null, null));

		assertAll(() -> assertEquals(mediaType, request.contentType()), () -> assertEquals("", request.text()));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "plain", "application/*", "*/*", "application/json\r\nX-Injected: yes", "" })
	void ofGivesNoBodyWhenTheMediaTypeIsIncorrect(String mediaType) {
		Body body = new Body(mediaType, null, null, List.of(scalar("team", "string", "{team}")), null);

		assertEquals(Optional.empty(), RequestBody.of(body, FILL, new RequestBytes(Long.MAX_VALUE)));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("bodiesWithAnIncorrectPlaceholder")
	void ofThrowsIllegalArgumentExceptionWithoutAPartOfTheTextWhenADefaultValueHasAnIncorrectPlaceholder(
			String kind, String secret, Body body) {
		IllegalArgumentException refusal = assertThrows(IllegalArgumentException.class,
				() -> RequestBody.of(body, FILL, new RequestBytes(Long.MAX_VALUE)));

		String message = String.valueOf(refusal.getMessage());
		assertAll(() -> assertFalse(message.contains(secret), "the text in " + message),
				() -> assertFalse(message.contains("unclosed"), "the placeholder in " + message));
	}

	static Stream<Arguments> bodiesWithAnIncorrectPlaceholder() {
		String secret = "Secret-" + UUID.randomUUID();
		Field subject = scalar("subject", "string", secret + " {unclosed");
		return Stream.of(arguments("JSON", secret, jsonBody(subject)),
				arguments("XML", secret, xmlBody(object("status", true, subject))),
				arguments("form", secret, new Body(FORM_TYPE, null, null, List.of(subject), null)),
				arguments("multipart", secret, new Body(MULTIPART_TYPE, null, null, List.of(subject), null)));
	}

	@Test
	void toStringShowsTheContentTypeAndNoTextWhenTheBodyHoldsAProtectedValue() {
		String text = new RequestBody(JSON_TYPE, "{\"token\": \"" + API_KEY + "\"}").toString();

		assertAll(() -> assertTrue(text.contains(JSON_TYPE), "the content type in " + text),
				() -> assertFalse(text.contains(API_KEY), "the protected value in " + text));
	}

	/** The body of {@link RequestBody#of}, which must be there. */
	private static RequestBody of(Body body) {
		Optional<RequestBody> request = RequestBody.of(body, FILL, new RequestBytes(Long.MAX_VALUE));
		assertTrue(request.isPresent(), "a body of the media type " + body.contentType());
		return request.get();
	}

	private static Body jsonBody(Field... fields) {
		return new Body(JSON_TYPE, null, null, List.of(fields), null);
	}

	/** An XML body with the root element. */
	private static Body xmlBody(Field root) {
		return new Body(XML_TYPE, null, null, List.of(root), null);
	}

	/** A field that is not required, with the default value in its JSON type, or none. */
	private static Field scalar(String name, String type, Object value) {
		return new Field(name, null, type, null, false, null, null, null, value);
	}

	private static Field object(String name, boolean required, Field... children) {
		return new Field(name, null, "object", null, required, null, List.of(children), null, null);
	}

	private static Field array(String name, boolean required, Items items, Field... indexedFields) {
		return new Field(name, null, "array", null, required, null, List.of(indexedFields), items, null);
	}

	/** An indexed field of an array outside an XML body, without a name. */
	private static Field indexed(int index, String type, Object value) {
		return new Field(null, index, type, null, false, null, null, null, value);
	}

	private static Field indexedObject(int index, Field... children) {
		return new Field(null, index, "object", null, false, null, List.of(children), null, null);
	}

	/** An indexed field of an array of an XML body, with its name. */
	private static Field namedIndexed(String name, int index, String type, Object value) {
		return new Field(name, index, type, null, false, null, null, null, value);
	}

	private static Field namedIndexedObject(String name, int index, Field... children) {
		return new Field(name, index, "object", null, false, null, List.of(children), null, null);
	}

	private static Items items(String type, Field... children) {
		return new Items(type, null, null, children.length == 0 ? null : List.of(children), null);
	}

	private static JsonNode json(String text) {
		try {
			return JSON.readTree(text);
		}
		catch (Exception notJson) {
			throw new AssertionError("The text is no JSON text.", notJson);
		}
	}

	/** The document of a well-formed XML text with its namespaces. The reader refuses a document type definition. */
	private static Document xml(String text) {
		try {
			DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
			factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
			factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
			factory.setNamespaceAware(true);
			factory.setCoalescing(true);
			return factory.newDocumentBuilder().parse(new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8)));
		}
		catch (Exception notXml) {
			throw new AssertionError("The text is no well-formed XML document.", notXml);
		}
	}

	private static List<Element> childElementsOf(Element element) {
		List<Element> children = new ArrayList<>();
		for (Node child = element.getFirstChild(); child != null; child = child.getNextSibling()) {
			if (child instanceof Element childElement) {
				children.add(childElement);
			}
		}
		return children;
	}

	/** Each pair of a form body as {@code name=value}, with the name and the value decoded in UTF-8. */
	private static List<String> decodedPairsOf(String text) {
		return Stream.of(text.split("&"))
			.map(pair -> pair.split("=", 2))
			.map(parts -> URLDecoder.decode(parts[0], StandardCharsets.UTF_8) + "="
					+ URLDecoder.decode(parts.length == 2 ? parts[1] : "", StandardCharsets.UTF_8))
			.toList();
	}

	/**
	 * The parts of a multipart body: the boundary comes from the content type. Each part starts after a delimiter line
	 * and ends with a line break before the next delimiter, and the last delimiter has {@code --} after it.
	 */
	private static List<Part> partsOf(RequestBody request) {
		String boundary = request.contentType().substring(BOUNDARY_START.length()).replace("\"", "");
		assertFalse(boundary.isEmpty(), "a boundary");
		String delimiter = "--" + boundary;
		assertTrue(request.text().contains(delimiter + "--"), "the closing delimiter");
		String[] sections = request.text().split(Pattern.quote(delimiter), -1);
		List<Part> parts = new ArrayList<>();
		for (int i = 1; i < sections.length && !sections[i].startsWith("--"); i++) {
			String section = sections[i];
			assertTrue(section.startsWith("\r\n") && section.endsWith("\r\n"), "the line breaks around a part");
			String content = section.substring(2, section.length() - 2);
			int end = content.indexOf("\r\n\r\n");
			assertTrue(end >= 0, "the empty line after the headers of a part");
			Map<String, String> headers = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
			for (String line : content.substring(0, end).split("\r\n")) {
				String[] header = line.split(":", 2);
				headers.put(header[0].trim(), header.length == 2 ? header[1].trim() : "");
			}
			String disposition = headers.getOrDefault("Content-Disposition", "");
			assertTrue(disposition.startsWith("form-data"), "the disposition form-data: " + disposition);
			parts.add(new Part(parameterOf(NAME, disposition), parameterOf(FILE_NAME, disposition), headers,
					content.substring(end + 4)));
		}
		return parts;
	}

	/** The value of the parameter of the header {@code Content-Disposition}; {@code null} when it has none. */
	private static String parameterOf(Pattern parameter, String disposition) {
		Matcher matcher = parameter.matcher(disposition);
		return matcher.find() ? matcher.group(1) : null;
	}

	/**
	 * A part of a multipart body.
	 *
	 * @param name     the name of the header {@code Content-Disposition}
	 * @param fileName the file name of the header {@code Content-Disposition}; {@code null} when it has none
	 * @param headers  the headers of the part, by a name that is not case-sensitive
	 * @param value    the content of the part
	 */
	private record Part(String name, String fileName, Map<String, String> headers, String value) {

	}

}
