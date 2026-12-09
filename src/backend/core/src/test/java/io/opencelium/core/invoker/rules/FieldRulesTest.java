package io.opencelium.core.invoker.rules;

import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.core.invoker.check.InvokerCheckRun.Found;

import static io.opencelium.core.invoker.check.InvokerCheckRun.changed;
import static io.opencelium.core.invoker.check.InvokerCheckRun.errorsOf;
import static io.opencelium.core.invoker.check.InvokerCheckRun.withBodies;
import static io.opencelium.core.invoker.check.InvokerCheckRun.withRequestBody;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The check names each incorrect field and each incorrect {@code items} of a body with its line number, its element
 * path and its error code:
 * <ul>
 * <li>Only an object or an array has child fields. A field without a type is a text.</li>
 * <li>Only an array has {@code items}, and an array always has {@code items}, also when it has indexed fields. A body
 * without a type is an object.</li>
 * <li>Only an array has indexed fields, and each field of an array is an indexed field. The indexes of the indexed
 * fields of 1 array start at 0 and have no gap and no repeat, in any order: an index that is not less than the number
 * of indexed fields, or that an earlier indexed field of the array has, is an error.</li>
 * <li>A field has a name. Outside an XML body, an indexed field of an array has no name, because the index is in its
 * place. An indexed field outside an array has the error of its index, and the error of its name only when it has no
 * name. In an XML body, each field has a name, also an indexed field and the root element.</li>
 * <li>In an XML body, a field name is an XML name of XML 1.0, also with letters outside ASCII, with an optional prefix,
 * {@code @} and such a name for an attribute and a namespace, or {@code #text}. The check does not look for the
 * declaration of a prefix. An attribute and {@code #text} have a simple type: string, integer, number or boolean.
 * Outside an XML body, such names are plain names and have no rule.</li>
 * <li>Only a field of a multipart body, also a child field and {@code items}, has the format {@code binary}.</li>
 * </ul>
 * 2 defects of 1 field are 2 errors. Each test changes the body of the second request of the example file, and some
 * tests also the body of the first response, so that the file has exactly the errors of those parts. An error in an
 * attribute has the path of the attribute, and an error of the field as a whole has the path of the field. The errors
 * are in the order of the file.
 */
class FieldRulesTest {

	private static final String BODY = "/invoker/operations/operation[2]/request/body";

	private static final String FIELD_1 = BODY + "/field[1]";

	private static final String RESPONSE_FIELD_1 = "/invoker/operations/operation[1]/responses/response[1]/body/field[1]";

	/** The first field of the body of the first response, on the line 20. */
	private static final String RESPONSE_FIELD_ID = "<field name=\"id\" type=\"integer\" format=\"int64\"/>";

	/** An XML name with an o umlaut and a sharp s, 2 letters outside ASCII. */
	private static final String GROESSE = "größe";

	@ParameterizedTest(name = "name=\"{0}\"")
	@ValueSource(strings = { "1ticket", "-ticket", "ticket id", "ticket#", "a:b:c", ":ticket", "ticket:", "@", "@1id",
			"@@id", "@:id", "@xmlns:", "#", "#TEXT", "#text2", "##text" })
	void checkGivesInvalidXmlNameAtTheNameWhenAFieldNameOfAnXmlBodyIsNoXmlNameAttributeOrText(String name) {
		String file = xml("<field name=\"ticket\" type=\"object\"><field name=\"" + name + "\" type=\"string\"/></field>");

		assertThat(errorsOf(file)).containsExactly(new Found(31, FIELD_1 + "/field[1]/@name", "invalid-xml-name"));
	}

	/**
	 * Attributes, namespaces with and without a prefix, element names with a prefix, a dot, a hyphen or an underscore,
	 * names with letters outside ASCII, the text of an element and a named indexed field are correct, so only the
	 * twelfth child of the root element has an error.
	 */
	@Test
	void checkGivesInvalidXmlNameOnlyAtTheIncorrectNameWhenTheOtherNamesAreAttributesNamespacesPrefixesAndText() {
		String file = xml("<field name=\"p:ticket\" type=\"object\">",
				"  <field name=\"@xmlns:p\" type=\"string\">urn:example:desk</field>",
				"  <field name=\"@xmlns\" type=\"string\">urn:example:default</field>",
				"  <field name=\"@id\" type=\"integer\"/>",
				"  <field name=\"@p:state\" type=\"boolean\"/>",
				"  <field name=\"#text\" type=\"string\"/>",
				"  <field name=\"p:note\"/>",
				"  <field name=\"ticket.id-2_x\" type=\"number\"/>",
				"  <field name=\"_x\" type=\"object\"/>",
				"  <field name=\"p:labels\" type=\"array\"><field name=\"p:label\" index=\"0\" type=\"string\"/>"
						+ "<items type=\"string\"/></field>",
				"  <field name=\"" + GROESSE + "\" type=\"integer\"/>",
				"  <field name=\"p:" + GROESSE + "\" type=\"string\"/>",
				"  <field name=\"2nd\" type=\"string\"/>",
				"</field>");

		assertThat(errorsOf(file)).containsExactly(new Found(43, FIELD_1 + "/field[12]/@name", "invalid-xml-name"));
	}

	/**
	 * The root element of the first body has the prefix {@code q}, which no {@code @xmlns:q} declares: the check does
	 * not look for the declaration, so only the second body has an error.
	 */
	@Test
	void checkGivesInvalidXmlNameOnlyAtTheIncorrectNameWhenAnotherXmlBodyHasAPrefixWithoutItsDeclaration() {
		String file = withBodies(
				"          <body contentType=\"application/xml\"><field name=\"q:ticket\" type=\"object\">"
						+ "<field name=\"q:id\" type=\"integer\"/><field name=\"@q:state\" type=\"string\"/></field></body>",
				bodyText("application/xml",
						"<field name=\"ticket\" type=\"object\"><field name=\"1abc\" type=\"string\"/></field>"));

		assertThat(errorsOf(file)).containsExactly(new Found(28, FIELD_1 + "/field[1]/@name", "invalid-xml-name"));
	}

	/** Names of the XML form are plain names in a JSON, form or multipart body, so only the XML body has an error. */
	@ParameterizedTest(name = "contentType=\"{0}\"")
	@ValueSource(strings = { "application/json", "application/vnd.api+json", "application/x-www-form-urlencoded",
			"multipart/form-data" })
	void checkGivesNoInvalidXmlNameWhenABodyThatIsNotXmlHasNamesWithTheCharactersOfTheXmlForm(String contentType) {
		String file = withBodies(
				"          <body contentType=\"" + contentType + "\"><field name=\"@odata.nextLink\" type=\"string\"/>"
						+ "<field name=\"#text\"/><field name=\"p:x\" type=\"integer\"/><field name=\"1st value\"/>"
						+ "</body>",
				bodyText("application/xml",
						"<field name=\"ticket\" type=\"object\"><field name=\"@\" type=\"string\"/></field>"));

		assertThat(errorsOf(file)).containsExactly(new Found(28, FIELD_1 + "/field[1]/@name", "invalid-xml-name"));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("xmlValuesThatAreNotSimple")
	void checkGivesXmlValueNotSimpleAtTheTypeWhenAnAttributeOrTextOfAnXmlBodyIsAnObjectOrAnArray(String form,
			String field) {
		String file = xml("<field name=\"ticket\" type=\"object\">" + field + "</field>");

		assertThat(errorsOf(file)).containsExactly(new Found(31, FIELD_1 + "/field[1]/@type", "xml-value-not-simple"));
	}

	static Stream<Arguments> xmlValuesThatAreNotSimple() {
		return Stream.of(
				arguments("an attribute of the type object", "<field name=\"@id\" type=\"object\"/>"),
				arguments("#text of the type object", "<field name=\"#text\" type=\"object\"/>"),
				arguments("a namespace of the type array",
						"<field name=\"@xmlns:p\" type=\"array\"><items type=\"string\"/></field>"),
				arguments("#text of the type array", "<field name=\"#text\" type=\"array\"><items type=\"string\"/></field>"));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("childFieldsOfSimpleParts")
	void checkGivesFieldsNotAllowedAtThePartWhenAFieldOrItemsThatIsNoObjectOrArrayHasChildFields(String form,
			String field, String path) {
		assertThat(errorsOf(json(field))).containsExactly(new Found(31, path, "fields-not-allowed"));
	}

	static Stream<Arguments> childFieldsOfSimpleParts() {
		return Stream.of(
				arguments("a string field",
						"<field name=\"note\" type=\"string\"><field name=\"text\" type=\"string\"/></field>", FIELD_1),
				arguments("a field without a type", "<field name=\"note\"><field name=\"text\"/></field>", FIELD_1),
				arguments("an integer field", "<field name=\"count\" type=\"integer\"><field name=\"text\"/></field>",
						FIELD_1),
				arguments("a boolean field", "<field name=\"open\" type=\"boolean\"><field name=\"text\"/></field>",
						FIELD_1),
				arguments("items of the type string",
						"<field name=\"labels\" type=\"array\"><items type=\"string\"><field name=\"text\"/></items>"
								+ "</field>",
						FIELD_1 + "/items"),
				arguments("items without a type",
						"<field name=\"labels\" type=\"array\"><items><field name=\"text\"/></items></field>",
						FIELD_1 + "/items"));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("itemsOfPartsThatAreNoArray")
	void checkGivesItemsNotAllowedAtThePartWhenAFieldOrItemsThatIsNoArrayHasItems(String form, String field,
			String path) {
		assertThat(errorsOf(json(field))).containsExactly(new Found(31, path, "items-not-allowed"));
	}

	static Stream<Arguments> itemsOfPartsThatAreNoArray() {
		return Stream.of(
				arguments("an object field", "<field name=\"owner\" type=\"object\"><items type=\"string\"/></field>",
						FIELD_1),
				arguments("a string field", "<field name=\"note\" type=\"string\"><items type=\"string\"/></field>",
						FIELD_1),
				arguments("a field without a type", "<field name=\"note\"><items type=\"string\"/></field>", FIELD_1),
				arguments("items of the type object",
						"<field name=\"rows\" type=\"array\"><items type=\"object\"><items type=\"string\"/></items>"
								+ "</field>",
						FIELD_1 + "/items"),
				arguments("items without a type",
						"<field name=\"rows\" type=\"array\"><items><items type=\"string\"/></items></field>",
						FIELD_1 + "/items"));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("bodiesThatAreNoArrayWithItems")
	void checkGivesItemsNotAllowedAtTheBodyWhenABodyThatIsNoArrayHasItems(String form, String body) {
		String file = withRequestBody("        " + body);

		assertThat(errorsOf(file)).containsExactly(new Found(30, BODY, "items-not-allowed"));
	}

	static Stream<Arguments> bodiesThatAreNoArrayWithItems() {
		return Stream.of(
				arguments("a JSON body without a type",
						"<body contentType=\"application/json\"><items type=\"string\"/></body>"),
				arguments("a JSON body of the type object",
						"<body contentType=\"application/json\" type=\"object\"><items type=\"string\"/></body>"),
				arguments("a form body without a type",
						"<body contentType=\"application/x-www-form-urlencoded\"><field name=\"state\"/>"
								+ "<items type=\"string\"/></body>"));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("arraysWithoutItems")
	void checkGivesMissingItemsAtThePartWhenAnArrayHasNoItems(String form, String file, int line, String path) {
		assertThat(errorsOf(file)).containsExactly(new Found(line, path, "missing-items"));
	}

	static Stream<Arguments> arraysWithoutItems() {
		return Stream.of(
				arguments("an array field", json("<field name=\"labels\" type=\"array\"/>"), 31, FIELD_1),
				arguments("an array field with indexed fields",
						json("<field name=\"pair\" type=\"array\"><field index=\"0\" type=\"string\"/>"
								+ "<field index=\"1\" type=\"integer\"/></field>"),
						31, FIELD_1),
				arguments("items of the type array",
						json("<field name=\"matrix\" type=\"array\"><items type=\"array\"/></field>"), 31,
						FIELD_1 + "/items"),
				arguments("an array field in items",
						json("<field name=\"rows\" type=\"array\"><items type=\"object\"><field name=\"cells\" "
								+ "type=\"array\"/></items></field>"),
						31, FIELD_1 + "/items/field[1]"),
				arguments("an array field of an XML body",
						xml("<field name=\"ticket\" type=\"object\"><field name=\"labels\" type=\"array\"/></field>"), 31,
						FIELD_1 + "/field[1]"),
				arguments("a JSON body of the type array",
						withRequestBody("        <body contentType=\"application/json\" type=\"array\"/>"), 30, BODY),
				arguments("a JSON body of the type array with an indexed field",
						withRequestBody("        <body contentType=\"application/json\" type=\"array\">"
								+ "<field index=\"0\" type=\"string\"/></body>"),
						30, BODY));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("indexedFieldsOfXmlParts")
	void checkGivesIndexedFieldNotAllowedAtTheIndexWhenANamedIndexedFieldOfAnXmlBodyIsNotInAnArray(String form,
			String field, String path) {
		assertThat(errorsOf(xml(field))).containsExactly(new Found(31, path, "indexed-field-not-allowed"));
	}

	static Stream<Arguments> indexedFieldsOfXmlParts() {
		return Stream.of(
				arguments("a field of an object",
						"<field name=\"ticket\" type=\"object\"><field name=\"id\" index=\"0\" type=\"string\"/></field>",
						FIELD_1 + "/field[1]/@index"),
				arguments("the root element", "<field name=\"ticket\" index=\"0\" type=\"object\"/>", FIELD_1 + "/@index"),
				arguments("a field of items of the type object",
						"<field name=\"ticket\" type=\"object\"><field name=\"labels\" type=\"array\"><items type=\"object\">"
								+ "<field name=\"label\" index=\"0\" type=\"string\"/></items></field></field>",
						FIELD_1 + "/field[1]/items/field[1]/@index"));
	}

	/** The field has 2 defects outside an XML body: it is an indexed field of an object, and it has no name. */
	@Test
	void checkGivesIndexedFieldNotAllowedAndMissingNameWhenAJsonObjectHasAnIndexedFieldWithoutAName() {
		String file = json("<field index=\"0\" type=\"string\"/>");

		assertThat(errorsOf(file)).containsExactlyInAnyOrder(
				new Found(31, FIELD_1 + "/@index", "indexed-field-not-allowed"),
				new Found(31, FIELD_1, "missing-name"));
	}

	/**
	 * The name of an indexed field is wrong only in an array, where the index takes its place. Outside an array, the
	 * index is the defect, and the name is correct.
	 */
	@Test
	void checkGivesOnlyIndexedFieldNotAllowedAtTheIndexWhenAJsonObjectHasAnIndexedFieldWithAName() {
		String file = json("<field name=\"first\" index=\"0\" type=\"string\"/>");

		assertThat(errorsOf(file)).containsExactly(new Found(31, FIELD_1 + "/@index", "indexed-field-not-allowed"));
	}

	/** The field has 2 independent defects in an XML body: a name that is no XML name, and the format binary. */
	@Test
	void checkGivesInvalidXmlNameAndBinaryNotAllowedWhenAFieldOfAnXmlBodyHasAnIncorrectNameAndTheFormatBinary() {
		String file = xml("<field name=\"ticket\" type=\"object\"><field name=\"1file\" type=\"string\" "
				+ "format=\"binary\"/></field>");

		assertThat(errorsOf(file)).containsExactlyInAnyOrder(
				new Found(31, FIELD_1 + "/field[1]/@name", "invalid-xml-name"),
				new Found(31, FIELD_1 + "/field[1]/@format", "binary-not-allowed"));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("fieldsOfArraysWithoutAnIndex")
	void checkGivesMissingIndexAtTheFieldWhenAFieldOfAnArrayHasNoIndex(String form, String file, int line,
			String path) {
		assertThat(errorsOf(file)).containsExactly(new Found(line, path, "missing-index"));
	}

	static Stream<Arguments> fieldsOfArraysWithoutAnIndex() {
		return Stream.of(
				arguments("a named field of a JSON array",
						json("<field name=\"pair\" type=\"array\"><field name=\"first\" type=\"string\"/>"
								+ "<items type=\"string\"/></field>"),
						31, FIELD_1 + "/field[1]"),
				arguments("a field without a name of a JSON array",
						json("<field name=\"pair\" type=\"array\"><field type=\"string\"/><items type=\"string\"/></field>"),
						31, FIELD_1 + "/field[1]"),
				arguments("a field of items of the type array",
						json("<field name=\"matrix\" type=\"array\"><items type=\"array\"><field name=\"cell\"/>"
								+ "<items type=\"string\"/></items></field>"),
						31, FIELD_1 + "/items/field[1]"),
				arguments("a named field of an XML array",
						xml("<field name=\"ticket\" type=\"object\"><field name=\"labels\" type=\"array\">"
								+ "<field name=\"label\" type=\"string\"/><items type=\"string\"/></field></field>"),
						31, FIELD_1 + "/field[1]/field[1]"),
				arguments("a field of a JSON body of the type array",
						withRequestBody("        <body contentType=\"application/json\" type=\"array\">"
								+ "<field name=\"first\"/><items type=\"string\"/></body>"),
						30, BODY + "/field[1]"));
	}

	/**
	 * Each indexed field of the array is on its own line: the field n, from 1, on the line 31 + n. An index that is not
	 * less than the number of indexed fields, or that an earlier indexed field has, is an error.
	 */
	@ParameterizedTest(name = "indexes {0}")
	@MethodSource("indexesWithAGapOrARepeat")
	void checkGivesInvalidIndexAtEachIndexThatIsTooLargeOrRepeatedWhenTheIndexesHaveAGapOrARepeat(String form,
			List<String> indexes, List<Integer> incorrectFields) {
		List<Found> expected = incorrectFields.stream()
			.map(field -> new Found(31 + field, FIELD_1 + "/field[" + field + "]/@index", "invalid-index"))
			.toList();

		assertThat(errorsOf(arrayWithIndexes(indexes))).containsExactlyElementsOf(expected);
	}

	static Stream<Arguments> indexesWithAGapOrARepeat() {
		return Stream.of(
				arguments("0 and 2", List.of("0", "2"), List.of(2)),
				arguments("0 and 0", List.of("0", "0"), List.of(2)),
				arguments("1 and 2", List.of("1", "2"), List.of(2)),
				arguments("1", List.of("1"), List.of(1)),
				arguments("0, 1 and 1", List.of("0", "1", "1"), List.of(3)),
				arguments("2, 0 and 3", List.of("2", "0", "3"), List.of(3)),
				arguments("0, 0 and 0", List.of("0", "0", "0"), List.of(2, 3)),
				arguments("5 and 6", List.of("5", "6"), List.of(1, 2)));
	}

	/** The indexes 1 and 0 have no gap and no repeat in another order, so only the second array has an error. */
	@Test
	void checkGivesInvalidIndexOnlyAtTheArrayWithAGapWhenTheOtherArrayHasItsIndexesInAnotherOrder() {
		String file = withBodies(
				"          <body contentType=\"application/json\"><field name=\"pair\" type=\"array\">"
						+ "<field index=\"1\" type=\"string\"/><field index=\"0\" type=\"integer\"/>"
						+ "<items type=\"boolean\"/></field></body>",
				bodyText("application/json", "<field name=\"pair\" type=\"array\">",
						"  <field index=\"0\" type=\"string\"/>", "  <field index=\"2\" type=\"string\"/>",
						"  <items type=\"string\"/>", "</field>"));

		assertThat(errorsOf(file)).containsExactly(new Found(30, FIELD_1 + "/field[2]/@index", "invalid-index"));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("repeatedIndexesOfOtherArrays")
	void checkGivesInvalidIndexAtTheSecondIndexWhenTheIndexedFieldsOfAnXmlArrayAnArrayBodyOrItemsHaveAGapOrARepeat(
			String form, String file, int line, String path) {
		assertThat(errorsOf(file)).containsExactly(new Found(line, path, "invalid-index"));
	}

	static Stream<Arguments> repeatedIndexesOfOtherArrays() {
		return Stream.of(
				arguments("an XML array with the indexes 0 and 2",
						xml("<field name=\"ticket\" type=\"object\"><field name=\"labels\" type=\"array\">"
								+ "<field name=\"first\" index=\"0\" type=\"string\"/>"
								+ "<field name=\"second\" index=\"2\" type=\"string\"/><items type=\"string\"/></field>"
								+ "</field>"),
						31, FIELD_1 + "/field[1]/field[2]/@index"),
				arguments("a JSON body of the type array with the indexes 0 and 0",
						withRequestBody("        <body contentType=\"application/json\" type=\"array\">"
								+ "<field index=\"0\"/><field index=\"0\"/><items type=\"string\"/></body>"),
						30, BODY + "/field[2]/@index"),
				arguments("items of the type array with the indexes 0 and 2",
						json("<field name=\"matrix\" type=\"array\"><items type=\"array\"><field index=\"0\"/>"
								+ "<field index=\"2\"/><items type=\"string\"/></items></field>"),
						31, FIELD_1 + "/items/field[2]/@index"));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("fieldsWithoutAName")
	void checkGivesMissingNameAtTheFieldWhenAFieldHasNoNameAndIsNoIndexedFieldOutsideAnXmlBody(String form,
			String file, String path) {
		assertThat(errorsOf(file)).containsExactly(new Found(31, path, "missing-name"));
	}

	/** The root element of an XML body without a name has this error and no error of the root. */
	static Stream<Arguments> fieldsWithoutAName() {
		return Stream.of(
				arguments("the root element of an XML body", xml("<field type=\"object\"/>"), FIELD_1),
				arguments("a field of an object of an XML body",
						xml("<field name=\"ticket\" type=\"object\"><field type=\"string\"/></field>"),
						FIELD_1 + "/field[1]"),
				arguments("an indexed field of an array of an XML body",
						xml("<field name=\"ticket\" type=\"object\"><field name=\"labels\" type=\"array\">"
								+ "<field index=\"0\" type=\"string\"/><items type=\"string\"/></field></field>"),
						FIELD_1 + "/field[1]/field[1]"),
				arguments("a field of items of an XML body",
						xml("<field name=\"ticket\" type=\"object\"><field name=\"labels\" type=\"array\">"
								+ "<items type=\"object\"><field type=\"string\"/></items></field></field>"),
						FIELD_1 + "/field[1]/items/field[1]"),
				arguments("a field of a JSON body", json("<field type=\"string\"/>"), FIELD_1),
				arguments("a field of an object of a JSON body",
						json("<field name=\"owner\" type=\"object\"><field type=\"string\"/></field>"),
						FIELD_1 + "/field[1]"),
				arguments("a field of items of the type object of a JSON body",
						json("<field name=\"rows\" type=\"array\"><items type=\"object\"><field type=\"string\"/></items>"
								+ "</field>"),
						FIELD_1 + "/items/field[1]"),
				arguments("a field of a form body",
						withRequestBody(bodyText("application/x-www-form-urlencoded", "<field type=\"string\"/>")),
						FIELD_1));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("namedIndexedFieldsOutsideXml")
	void checkGivesNameWithIndexNotAllowedAtTheNameWhenAnIndexedFieldOfAnArrayOutsideAnXmlBodyHasAName(String form,
			String file, int line, String path) {
		assertThat(errorsOf(file)).containsExactly(new Found(line, path, "name-with-index-not-allowed"));
	}

	static Stream<Arguments> namedIndexedFieldsOutsideXml() {
		return Stream.of(
				arguments("an array of a JSON body",
						json("<field name=\"pair\" type=\"array\"><field name=\"first\" index=\"0\" type=\"string\"/>"
								+ "<items type=\"string\"/></field>"),
						31, FIELD_1 + "/field[1]/@name"),
				arguments("a JSON body of the type array",
						withRequestBody("        <body contentType=\"application/json\" type=\"array\">"
								+ "<field name=\"first\" index=\"0\"/><items type=\"string\"/></body>"),
						30, BODY + "/field[1]/@name"),
				arguments("an array of a multipart body",
						withRequestBody(bodyText("multipart/form-data",
								"<field name=\"files\" type=\"array\"><field name=\"first\" index=\"0\" type=\"string\" "
										+ "format=\"binary\"/><items type=\"string\" format=\"binary\"/></field>")),
						31, FIELD_1 + "/field[1]/@name"));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("binaryOutsideMultipart")
	void checkGivesBinaryNotAllowedAtTheFormatWhenAFieldOrItemsOutsideAMultipartBodyHasTheFormatBinary(String form,
			String file, String path) {
		assertThat(errorsOf(file)).containsExactly(new Found(31, path, "binary-not-allowed"));
	}

	static Stream<Arguments> binaryOutsideMultipart() {
		return Stream.of(
				arguments("a string field of a JSON body", json("<field name=\"file\" type=\"string\" format=\"binary\"/>"),
						FIELD_1 + "/@format"),
				arguments("a field without a type of a JSON body", json("<field name=\"file\" format=\"binary\"/>"),
						FIELD_1 + "/@format"),
				arguments("items of a JSON array",
						json("<field name=\"files\" type=\"array\"><items type=\"string\" format=\"binary\"/></field>"),
						FIELD_1 + "/items/@format"),
				arguments("a field of a form body",
						withRequestBody(bodyText("application/x-www-form-urlencoded",
								"<field name=\"file\" type=\"string\" format=\"binary\"/>")),
						FIELD_1 + "/@format"),
				arguments("a field of an XML body",
						xml("<field name=\"ticket\" type=\"object\"><field name=\"file\" type=\"string\" "
								+ "format=\"binary\"/></field>"),
						FIELD_1 + "/field[1]/@format"));
	}

	/**
	 * A file field, an array of files and a file in an object field of a multipart body are correct, so only the JSON
	 * body has an error.
	 */
	@Test
	void checkGivesBinaryNotAllowedOnlyAtTheJsonBodyWhenTheFieldsOfAMultipartBodyHaveTheFormatBinary() {
		String file = withBodies(
				"          <body contentType=\"multipart/form-data; boundary=desk\"><field name=\"file\" type=\"string\" "
						+ "format=\"binary\"/><field name=\"files\" type=\"array\"><items type=\"string\" "
						+ "format=\"binary\"/></field><field name=\"meta\" type=\"object\"><field name=\"icon\" "
						+ "format=\"binary\"/></field></body>",
				bodyText("application/json", "<field name=\"file\" type=\"string\" format=\"binary\"/>"));

		assertThat(errorsOf(file)).containsExactly(new Found(28, FIELD_1 + "/@format", "binary-not-allowed"));
	}

	/** The field of the first response is before the fields of the second request in the file. */
	@Test
	void checkGivesBothErrorsInTheOrderOfTheFileWhenAFieldOfTheResponseAndAFieldOfTheRequestAreIncorrect() {
		String file = changed(arrayWithIndexes(List.of("0", "2")), RESPONSE_FIELD_ID,
				"<field name=\"id\" type=\"string\" format=\"binary\"/>");

		assertThat(errorsOf(file)).containsExactly(
				new Found(20, RESPONSE_FIELD_1 + "/@format", "binary-not-allowed"),
				new Found(33, FIELD_1 + "/field[2]/@index", "invalid-index"));
	}

	/**
	 * The text of a body of the second request: the start tag of the body on the first line, each field on its own
	 * line after it, and the end tag on the last line.
	 */
	private static String bodyText(String contentType, String... lines) {
		StringBuilder body = new StringBuilder("        <body contentType=\"").append(contentType).append("\">\n");
		for (String line : lines) {
			body.append("          ").append(line).append('\n');
		}
		return body.append("        </body>").toString();
	}

	/** The example file with a JSON body of the second request: the body on the line 30, the line n on 30 + n. */
	private static String json(String... lines) {
		return withRequestBody(bodyText("application/json", lines));
	}

	/** The example file with an XML body of the second request: the body on the line 30, the line n on 30 + n. */
	private static String xml(String... lines) {
		return withRequestBody(bodyText("application/xml", lines));
	}

	/**
	 * The example file with a JSON body of the second request with 1 array field on the line 31, which has 1 indexed
	 * field for each index, each on its own line, and items.
	 */
	private static String arrayWithIndexes(List<String> indexes) {
		Stream<String> fields = indexes.stream()
			.map(index -> "  <field index=\"" + index + "\" type=\"string\"/>");
		return json(Stream
			.concat(Stream.concat(Stream.of("<field name=\"pair\" type=\"array\">"), fields),
					Stream.of("  <items type=\"string\"/>", "</field>"))
			.toArray(String[]::new));
	}

}
