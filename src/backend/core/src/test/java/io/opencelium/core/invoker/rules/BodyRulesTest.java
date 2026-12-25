package io.opencelium.core.invoker.rules;

import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.core.invoker.check.InvokerCheckRun.Found;

import static io.opencelium.core.invoker.check.InvokerCheckRun.errorsOf;
import static io.opencelium.core.invoker.check.InvokerCheckRun.withBodies;
import static io.opencelium.core.invoker.check.InvokerCheckRun.withRequestBody;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The check names each incorrect body with its line number, its element path and its error code. The media type of a
 * body, {@code contentType}, gives the kind of the body. The type and the subtype are not case-sensitive, and a
 * parameter such as {@code charset} does not change the kind:
 * <ul>
 * <li>JSON: {@code application/json} and each {@code +json} type. XML: {@code application/xml}, {@code text/xml} and
 * each {@code +xml} type. Form: {@code application/x-www-form-urlencoded}. Multipart: {@code multipart/form-data}.</li>
 * <li>Text or binary: each other media type. Such a body has no type, no fields and no items, and it has 1 error at the
 * body, whatever of them it has: the rules of the fields do not examine it.</li>
 * <li>A media type is a type and a subtype, without a wildcard and without a control character other than the tab. The
 * media type of a request also has no character outside ISO-8859-1, because a header cannot have it. A body with
 * another contentType has no kind, so it has only this error: no rule of a kind and no rule of the fields examines
 * it.</li>
 * <li>Only a JSON body has the attribute {@code graphql}, with the value {@code true} or {@code false}. A GraphQL body,
 * with {@code graphql="true"}, has the top-level field {@code query}, a text: the type {@code string} or no type.</li>
 * <li>An XML body is an object with exactly 1 top-level field, the root element. The root element is no attribute,
 * no {@code #text} and no array.</li>
 * </ul>
 * Each test changes the bodies of the example file, so that the file has exactly the errors of those bodies. An error
 * in an attribute has the path of the attribute, and an error of the body as a whole has the path of the body. The
 * errors are in the order of the file.
 */
class BodyRulesTest {

	private static final String REQUEST_BODY = "/invoker/operations/operation[2]/request/body";

	private static final String RESPONSE_BODY = "/invoker/operations/operation[1]/responses/response[1]/body";

	@ParameterizedTest(name = "contentType=\"{0}\"")
	@ValueSource(strings = { "json", "", "application/", "/json", "text plain", "*/*", "application/*", "*/json" })
	void checkGivesInvalidMediaTypeAtTheContentTypeWhenItIsNoTypeAndSubtypeOrHasAWildcard(String contentType) {
		String file = withRequestBody("        <body contentType=\"" + contentType + "\"/>");

		assertThat(errorsOf(file))
			.containsExactly(new Found(30, REQUEST_BODY + "/@contentType", "invalid-media-type"));
	}

	/**
	 * The media type becomes the header {@code Content-Type} of a request, so a control character, also in a
	 * parameter, is an error: a line break would start another header. A character reference keeps the character in
	 * the value of an attribute.
	 */
	@ParameterizedTest(name = "contentType=\"{0}\"")
	@ValueSource(strings = { "application/json;&#13;&#10;X-Injected: 1", "application/json&#10;",
			"text/plain; charset=utf-8&#13;", "application/xml; a=&#127;", "application/json; a=&#133;" })
	void checkGivesInvalidMediaTypeAtTheContentTypeWhenItHasAControlCharacter(String contentType) {
		String file = withRequestBody("        <body contentType=\"" + contentType + "\"/>");

		assertThat(errorsOf(file))
			.containsExactly(new Found(30, REQUEST_BODY + "/@contentType", "invalid-media-type"));
	}

	/**
	 * Both bodies have the same media type and an indexed field outside an array. Core never sends the media type of a
	 * response, so it is correct there, and the rules of the fields examine the field. The body of the request has only
	 * the error of its media type.
	 */
	@Test
	void checkGivesInvalidMediaTypeOnlyAtTheRequestWhenBothMediaTypesHaveACharacterOutsideIso88591() {
		String body = "<body contentType=\"application/json; note=\u0416\"><field name=\"note\" index=\"0\"/></body>";
		String file = withBodies("          " + body, "        " + body);

		assertThat(errorsOf(file)).containsExactly(
				new Found(19, RESPONSE_BODY + "/field[1]/@index", "indexed-field-not-allowed"),
				new Found(27, REQUEST_BODY + "/@contentType", "invalid-media-type"));
	}

	/** A suffix, a parameter and another case of the letters make no error. */
	@Test
	void checkGivesInvalidMediaTypeOnlyAtTheWildcardWhenTheOtherBodyHasASuffixAParameterAndCapitalLetters() {
		String file = withBodies(
				"          <body contentType=\"Application/Problem+JSON; charset=utf-8\">"
						+ "<field name=\"title\" type=\"string\"/></body>",
				"        <body contentType=\"*/*\"/>");

		assertThat(errorsOf(file))
			.containsExactly(new Found(27, REQUEST_BODY + "/@contentType", "invalid-media-type"));
	}

	/** The field is an indexed field outside an array, which a body of a kind would refuse. */
	@Test
	void checkGivesOnlyInvalidMediaTypeWhenABodyWithAnIncorrectContentTypeHasAnIncorrectField() {
		String file = withRequestBody("        <body contentType=\"json\"><field index=\"0\" type=\"string\"/></body>");

		assertThat(errorsOf(file))
			.containsExactly(new Found(30, REQUEST_BODY + "/@contentType", "invalid-media-type"));
	}

	@Test
	void checkGivesBodyFieldsNotAllowedAtTheBodyWhenATextPlainBodyHasAField() {
		String file = withRequestBody("        <body contentType=\"text/plain\">\n"
				+ "          <field name=\"note\" type=\"string\"/>\n"
				+ "        </body>");

		assertThat(errorsOf(file)).containsExactly(new Found(30, REQUEST_BODY, "body-fields-not-allowed"));
	}

	@ParameterizedTest(name = "contentType=\"{0}\"")
	@ValueSource(strings = { "text/plain; charset=utf-8", "Text/Plain", "text/csv", "text/html",
			"application/octet-stream", "image/png", "application/pdf", "multipart/mixed" })
	void checkGivesBodyFieldsNotAllowedAtTheBodyWhenTheMediaTypeIsNoJsonXmlFormOrMultipartTypeAndTheBodyHasAField(
			String contentType) {
		String file = withRequestBody(
				"        <body contentType=\"" + contentType + "\"><field name=\"note\" type=\"string\"/></body>");

		assertThat(errorsOf(file)).containsExactly(new Found(30, REQUEST_BODY, "body-fields-not-allowed"));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("textBodiesWithAShape")
	void checkGivesOneBodyFieldsNotAllowedAtTheBodyWhenATextBodyHasAnyTypeFieldsOrItems(String form, String body) {
		String file = withRequestBody("        " + body);

		assertThat(errorsOf(file)).containsExactly(new Found(30, REQUEST_BODY, "body-fields-not-allowed"));
	}

	static Stream<Arguments> textBodiesWithAShape() {
		return Stream.of(
				arguments("the type object", "<body contentType=\"text/plain\" type=\"object\"/>"),
				arguments("the type array without items", "<body contentType=\"text/plain\" type=\"array\"/>"),
				arguments("items", "<body contentType=\"text/plain\"><items type=\"string\"/></body>"),
				arguments("the type array, a field without an index and items",
						"<body contentType=\"application/octet-stream\" type=\"array\"><field name=\"part\" "
								+ "type=\"string\"/><items type=\"string\"/></body>"));
	}

	@Test
	void checkGivesBodyFieldsNotAllowedOnlyAtTheTextBodyWithAFieldWhenTheOtherTextBodyHasNone() {
		String file = withBodies("          <body contentType=\"application/octet-stream\"/>",
				"        <body contentType=\"text/plain\"><field name=\"note\"/></body>");

		assertThat(errorsOf(file)).containsExactly(new Found(27, REQUEST_BODY, "body-fields-not-allowed"));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("bodiesThatAreNotJsonWithGraphql")
	void checkGivesGraphqlNotAllowedAtTheAttributeWhenABodyThatIsNotJsonHasIt(String form, String body) {
		String file = withRequestBody("        " + body);

		assertThat(errorsOf(file)).containsExactly(new Found(30, REQUEST_BODY + "/@graphql", "graphql-not-allowed"));
	}

	static Stream<Arguments> bodiesThatAreNotJsonWithGraphql() {
		return Stream.of(
				arguments("an XML body with graphql true",
						"<body contentType=\"application/xml\" graphql=\"true\"><field name=\"ticket\" "
								+ "type=\"object\"/></body>"),
				arguments("an XML body with graphql false",
						"<body contentType=\"text/xml\" graphql=\"false\"><field name=\"ticket\" type=\"object\"/>"
								+ "</body>"),
				arguments("a text body with graphql true", "<body contentType=\"text/plain\" graphql=\"true\"/>"),
				arguments("a binary body with graphql false",
						"<body contentType=\"application/octet-stream\" graphql=\"false\"/>"),
				arguments("a form body with graphql true and a field query",
						"<body contentType=\"application/x-www-form-urlencoded\" graphql=\"true\"><field name=\"query\" "
								+ "type=\"string\"/></body>"),
				arguments("a multipart body with graphql false",
						"<body contentType=\"multipart/form-data\" graphql=\"false\"><field name=\"file\" "
								+ "type=\"string\" format=\"binary\"/></body>"));
	}

	@Test
	void checkGivesGraphqlNotAllowedOnlyAtTheXmlBodyWhenAJsonBodyHasGraphqlFalse() {
		String file = withBodies(
				"          <body contentType=\"application/json\" graphql=\"false\"><field name=\"id\" "
						+ "type=\"integer\"/></body>",
				"        <body contentType=\"application/soap+xml\" graphql=\"false\"><field name=\"ticket\" "
						+ "type=\"object\"/></body>");

		assertThat(errorsOf(file)).containsExactly(new Found(27, REQUEST_BODY + "/@graphql", "graphql-not-allowed"));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("graphqlBodiesWithoutAQuery")
	void checkGivesMissingGraphqlQueryAtTheBodyWhenAGraphqlBodyHasNoTopLevelTextFieldQuery(String form,
			String body) {
		String file = withRequestBody("        " + body);

		assertThat(errorsOf(file)).containsExactly(new Found(30, REQUEST_BODY, "missing-graphql-query"));
	}

	static Stream<Arguments> graphqlBodiesWithoutAQuery() {
		String graphql = "<body contentType=\"application/json\" graphql=\"true\">";
		return Stream.of(
				arguments("no field", "<body contentType=\"application/json\" graphql=\"true\"/>"),
				arguments("no field query", graphql + "<field name=\"search\" type=\"string\"/></body>"),
				arguments("a field query of the type integer", graphql + "<field name=\"query\" type=\"integer\"/></body>"),
				arguments("a field query of the type object",
						graphql + "<field name=\"query\" type=\"object\"><field name=\"text\" type=\"string\"/></field>"
								+ "</body>"),
				arguments("a field query of the type array",
						graphql + "<field name=\"query\" type=\"array\"><items type=\"string\"/></field></body>"),
				arguments("a field query only in an object field",
						graphql + "<field name=\"data\" type=\"object\"><field name=\"query\" type=\"string\"/></field>"
								+ "</body>"),
				arguments("a field Query with a capital letter", graphql + "<field name=\"Query\" type=\"string\"/></body>"),
				arguments("a +json body without a field query",
						"<body contentType=\"application/vnd.desk+json\" graphql=\"true\"><field name=\"variables\" "
								+ "type=\"object\"/></body>"));
	}

	@Test
	void checkGivesMissingGraphqlQueryOnlyAtTheBodyWithoutQueryWhenTheOtherGraphqlBodyHasAQueryWithoutAType() {
		String file = withBodies(
				"          <body contentType=\"application/json\" graphql=\"true\"><field name=\"query\"/>"
						+ "<field name=\"variables\" type=\"object\"/></body>",
				"        <body contentType=\"application/json\" graphql=\"true\"><field name=\"variables\" "
						+ "type=\"object\"/></body>");

		assertThat(errorsOf(file)).containsExactly(new Found(27, REQUEST_BODY, "missing-graphql-query"));
	}

	/**
	 * Only a JSON body has the attribute {@code graphql}, so each of these bodies is a JSON body: a GraphQL body
	 * without a query, and no body that must not have the attribute.
	 */
	@ParameterizedTest(name = "contentType=\"{0}\"")
	@ValueSource(strings = { "application/json", "APPLICATION/JSON; charset=utf-8", "application/problem+json",
			"application/vnd.api+json" })
	void checkGivesMissingGraphqlQueryAndNoGraphqlNotAllowedWhenTheMediaTypeIsAJsonType(String contentType) {
		String file = withRequestBody("        <body contentType=\"" + contentType + "\" graphql=\"true\">"
				+ "<field name=\"variables\" type=\"object\"/></body>");

		assertThat(errorsOf(file)).containsExactly(new Found(30, REQUEST_BODY, "missing-graphql-query"));
	}

	/** The root element is an indexed field of the array, so the body has 1 field and no other error. */
	@Test
	void checkGivesInvalidXmlRootAtTheTypeWhenAnXmlBodyIsAnArray() {
		String file = withRequestBody("        <body contentType=\"application/xml\" type=\"array\">"
				+ "<field name=\"ticket\" index=\"0\" type=\"object\"/><items type=\"object\"/></body>");

		assertThat(errorsOf(file)).containsExactly(new Found(30, REQUEST_BODY + "/@type", "invalid-xml-root"));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("xmlBodiesWithoutOneRootElement")
	void checkGivesInvalidXmlRootAtTheBodyWhenAnXmlBodyHasNotExactlyOneRootElement(String form, String fields) {
		String file = withRequestBody("        <body contentType=\"application/xml\">" + fields + "</body>");

		assertThat(errorsOf(file)).containsExactly(new Found(30, REQUEST_BODY, "invalid-xml-root"));
	}

	static Stream<Arguments> xmlBodiesWithoutOneRootElement() {
		return Stream.of(
				arguments("no field", ""),
				arguments("2 fields",
						"<field name=\"ticket\" type=\"object\"/><field name=\"note\" type=\"object\"/>"),
				arguments("an attribute as its field", "<field name=\"@id\" type=\"string\"/>"),
				arguments("#text as its field", "<field name=\"#text\" type=\"string\"/>"),
				arguments("an array as its field",
						"<field name=\"tickets\" type=\"array\"><items type=\"object\"/></field>"));
	}

	/** Each media type is an XML type, so the body without a field has no root element. */
	@ParameterizedTest(name = "contentType=\"{0}\"")
	@ValueSource(strings = { "application/xml", "text/xml", "application/soap+xml",
			"application/atom+xml; charset=utf-8", "Application/XML", "TEXT/XML" })
	void checkGivesInvalidXmlRootAtTheBodyWhenTheMediaTypeIsAnXmlTypeAndTheBodyHasNoField(String contentType) {
		String file = withRequestBody("        <body contentType=\"" + contentType + "\"/>");

		assertThat(errorsOf(file)).containsExactly(new Found(30, REQUEST_BODY, "invalid-xml-root"));
	}

	/** The body has 2 independent defects: items without the type array, and no root element. */
	@Test
	void checkGivesItemsNotAllowedAndInvalidXmlRootAtTheBodyWhenAnXmlBodyHasItemsAndNoField() {
		String file = withRequestBody("        <body contentType=\"application/xml\"><items type=\"string\"/></body>");

		assertThat(errorsOf(file)).containsExactlyInAnyOrder(new Found(30, REQUEST_BODY, "items-not-allowed"),
				new Found(30, REQUEST_BODY, "invalid-xml-root"));
	}

	/** The root element of the first body has no type, so it is a text, and its body has the type object. */
	@Test
	void checkGivesInvalidXmlRootOnlyAtTheBodyWithTwoRootElementsWhenTheOtherXmlBodyHasTheTypeObject() {
		String file = withBodies(
				"          <body contentType=\"application/xml\" type=\"object\"><field name=\"ticket\"/></body>",
				"        <body contentType=\"text/xml\"><field name=\"first\" type=\"object\"/>"
						+ "<field name=\"second\" type=\"object\"/></body>");

		assertThat(errorsOf(file)).containsExactly(new Found(27, REQUEST_BODY, "invalid-xml-root"));
	}

	/** The body of the first response is before the body of the second request in the file. */
	@Test
	void checkGivesBothErrorsInTheOrderOfTheFileWhenTheResponseAndTheRequestHaveAnIncorrectBody() {
		String file = withBodies("          <body contentType=\"text/plain\"><field name=\"note\"/></body>",
				"        <body contentType=\"application/*\"/>");

		assertThat(errorsOf(file)).containsExactly(new Found(19, RESPONSE_BODY, "body-fields-not-allowed"),
				new Found(27, REQUEST_BODY + "/@contentType", "invalid-media-type"));
	}

	/** The error of the field in the response is before the error of the body of the request in the file. */
	@Test
	void checkGivesTheErrorOfAFieldAndTheErrorOfABodyInTheOrderOfTheFileWhenBothAreIncorrect() {
		String file = withBodies(
				"          <body contentType=\"application/json\"><field name=\"file\" type=\"string\" "
						+ "format=\"binary\"/></body>",
				"        <body contentType=\"text/xml\" graphql=\"true\"><field name=\"ticket\" type=\"object\"/></body>");

		assertThat(errorsOf(file)).containsExactly(
				new Found(19, RESPONSE_BODY + "/field[1]/@format", "binary-not-allowed"),
				new Found(27, REQUEST_BODY + "/@graphql", "graphql-not-allowed"));
	}

}
