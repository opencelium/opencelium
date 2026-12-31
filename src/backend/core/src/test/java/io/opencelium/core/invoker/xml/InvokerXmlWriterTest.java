package io.opencelium.core.invoker.xml;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import javax.xml.xpath.XPathConstants;
import javax.xml.xpath.XPathExpressionException;
import javax.xml.xpath.XPathFactory;

import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;
import org.w3c.dom.NodeList;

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
import io.opencelium.core.invoker.check.InvokerCheckRun;
import io.opencelium.core.testsupport.assertion.InvokerFileAssertions;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The invoker writer writes an invoker model as an invoker file without a loss. An attribute with its default value
 * stays, for example {@code required="false"}, and a flag that the model does not have is no attribute. A list element
 * without a child stays apart from a list element that the model does not have, and a part that the model does not
 * have is no element. Each text and each attribute value reads back as it is: with its spaces, line breaks, carriage
 * returns and tabs, with the characters of markup, and with characters outside ASCII. A default value of 1,000 digits
 * and a decimal with a positive exponent read back as the same number.
 */
class InvokerXmlWriterTest {

	/** A whole number of 1,000 digits, the longest text of a number that an invoker file can give. */
	private static final String THOUSAND_DIGITS = "1234567890".repeat(100);

	/** The default value of the field {@code priority} of the example file. */
	private static final String PRIORITY_FIELD = "<field name=\"priority\" type=\"integer\">3</field>";

	/** A text with each character of markup, both quotation marks, and the end of a CDATA section. */
	private static final String MARKUP = "<b>bold</b> & \"quoted\" 'single' ]]> end";

	/** A text with spaces around it, new lines, a carriage return and a tab. */
	private static final String LINES = "  first line\n  second line\r\nthird\tline  ";

	/** A text with characters outside ASCII, also a character outside the Basic Multilingual Plane. */
	private static final String OUTSIDE_ASCII = "Zürich – 東京 – 😀";

	@Test
	void writeKeepsEachFlagWithTheValueFalseAndWritesNoAttributeWhenTheModelDoesNotHaveTheFlag() throws IOException {
		Field falseField = new Field("internal", null, "boolean", null, false, false, null, null, false);
		Field absentField = new Field("note", null, "boolean", null, null, null, null, null, null);
		Parameter falseParameter = new Parameter("ids", "query", "array", null, false, "form", false,
				new Items("string", null, false, null, null), null);
		Parameter absentParameter = new Parameter("tags", "query", "array", null, null, null, null,
				new Items("string", null, null, null, null), null);
		Request request = new Request("POST", "{url}/notes", List.of(falseParameter, absentParameter),
				List.of(new Header("X-Trace", false, null), new Header("X-Span", null, null)),
				new Body("application/json", "object", false, List.of(falseField, absentField), null));
		Response response = new Response("200", null, new Body("application/json", null, null, null, null),
				List.of(new ErrorCondition("body.$.error", false, null, null),
						new ErrorCondition("body.$.fault", null, null, null)));
		Invoker model = new Invoker(1, "Flag Desk", null, null, null, null,
				List.of(new ConfigItem("url", "public", false, null, null, null),
						new ConfigItem("apiKey", "protected", null, null, null, null)),
				null, null, null,
				List.of(new Operation("addNote", "Add a note", null, request, null, List.of(response))));

		Document file = InvokerFileAssertions.document(written(model));

		assertThat(values(file, "//item[@name='url']/@required")).as("required of the item url").containsExactly("false");
		assertThat(values(file, "//item[@name='apiKey']/@required")).as("required of the item apiKey").isEmpty();
		assertThat(values(file, "//param[@name='ids']/@required")).as("required of ids").containsExactly("false");
		assertThat(values(file, "//param[@name='ids']/@explode")).as("explode of ids").containsExactly("false");
		assertThat(values(file, "//param[@name='ids']/items/@nullable")).as("nullable of the items of ids")
			.containsExactly("false");
		assertThat(values(file, "//param[@name='tags']/@required")).as("required of tags").isEmpty();
		assertThat(values(file, "//param[@name='tags']/@explode")).as("explode of tags").isEmpty();
		assertThat(values(file, "//param[@name='tags']/items/@nullable")).as("nullable of the items of tags").isEmpty();
		assertThat(values(file, "//header[@name='X-Trace']/@required")).as("required of X-Trace")
			.containsExactly("false");
		assertThat(values(file, "//header[@name='X-Span']/@required")).as("required of X-Span").isEmpty();
		assertThat(values(file, "//request/body/@graphql")).as("graphql of the request body").containsExactly("false");
		assertThat(values(file, "//response/body/@graphql")).as("graphql of the response body").isEmpty();
		assertThat(values(file, "//field[@name='internal']/@required")).as("required of internal")
			.containsExactly("false");
		assertThat(values(file, "//field[@name='internal']/@nullable")).as("nullable of internal")
			.containsExactly("false");
		assertThat(values(file, "//field[@name='internal']")).as("the default value of internal")
			.containsExactly("false");
		assertThat(values(file, "//field[@name='note']/@required")).as("required of note").isEmpty();
		assertThat(values(file, "//field[@name='note']/@nullable")).as("nullable of note").isEmpty();
		assertThat(values(file, "//errorIf[@path='body.$.error']/@exists")).as("exists of the first error condition")
			.containsExactly("false");
		assertThat(values(file, "//errorIf[@path='body.$.fault']/@exists")).as("exists of the second error condition")
			.isEmpty();
	}

	@Test
	void writeGivesAListElementWithoutAChildAndNoElementApartWhenOnePartHasAnEmptyListAndAnotherPartHasNone()
			throws IOException {
		Operation emptyLists = new Operation("listTickets", "List the tickets", null,
				new Request("GET", "{url}/tickets", List.of(), List.of(), null), null,
				List.of(new Response("200", List.of(), null, null)));
		Operation noLists = new Operation("listNotes", "List the notes", null,
				new Request("GET", "{url}/notes", null, null, null), null,
				List.of(new Response("201", null, null, null)));
		Invoker withEmptyLists = new Invoker(1, "List Desk", null, null, null, List.of(), List.of(), null, null, null,
				List.of(emptyLists, noLists));
		Invoker withoutTags = new Invoker(1, "Plain Desk", null, null, null, null,
				List.of(new ConfigItem("url", "public", true, null, null, "https://desk.example.com")), null, null,
				null, List.of(noLists));

		Document file = InvokerFileAssertions.document(written(withEmptyLists));
		Document plain = InvokerFileAssertions.document(written(withoutTags));

		assertThat(values(file, "/invoker/tags")).as("the empty tags").hasSize(1);
		assertThat(values(file, "/invoker/tags/*")).as("the children of the empty tags").isEmpty();
		assertThat(values(file, "/invoker/config")).as("the empty config").hasSize(1);
		assertThat(values(file, "/invoker/config/*")).as("the children of the empty config").isEmpty();
		assertThat(values(file, "//operation[@id='listTickets']/request/params")).as("the empty params").hasSize(1);
		assertThat(values(file, "//operation[@id='listTickets']/request/params/*")).as("the children of the params")
			.isEmpty();
		assertThat(values(file, "//operation[@id='listTickets']/request/headers")).as("the empty request headers")
			.hasSize(1);
		assertThat(values(file, "//operation[@id='listTickets']/request/headers/*"))
			.as("the children of the request headers").isEmpty();
		assertThat(values(file, "//response[@status='200']/headers")).as("the empty response headers").hasSize(1);
		assertThat(values(file, "//response[@status='200']/headers/*")).as("the children of the response headers")
			.isEmpty();
		assertThat(values(file, "//operation[@id='listNotes']/request/params")).as("the params of listNotes")
			.isEmpty();
		assertThat(values(file, "//operation[@id='listNotes']/request/headers")).as("the headers of listNotes")
			.isEmpty();
		assertThat(values(file, "//response[@status='201']/headers")).as("the headers of the response 201").isEmpty();
		assertThat(values(file, "/invoker/description | /invoker/hint | /invoker/license | /invoker/authentication"))
			.as("the parts that the model does not have").isEmpty();
		assertThat(values(file, "/invoker/operations/@test")).as("the test operation").isEmpty();
		assertThat(values(file, "//pagination | //body | //errorIf | //operation/description"))
			.as("the parts of the operations that the model does not have").isEmpty();
		assertThat(values(plain, "/invoker/tags")).as("the tags of the model without tags").isEmpty();
	}

	@Test
	void writeGivesEachTextAndEachAttributeValueAsItIsWhenTheyHaveMarkupLineBreaksAndCharactersOutsideAscii()
			throws IOException {
		Field world = new Field("world", null, "string", null, null, null, null, null, OUTSIDE_ASCII);
		Field lines = new Field("lines", null, "string", null, null, null, null, null, LINES);
		Request request = new Request("POST", "{url}/notes", null, List.of(new Header("X-Note", null, MARKUP)),
				new Body("application/json", null, null, List.of(world, lines), null));
		Response response = new Response("200", null, null,
				List.of(new ErrorCondition("body.$.error", null, LINES, MARKUP)));
		Invoker model = new Invoker(1, "Text Desk", MARKUP + LINES, OUTSIDE_ASCII, LINES, List.of(OUTSIDE_ASCII, MARKUP),
				List.of(new ConfigItem("greeting", "public", null, null, null, LINES)), null, null, null,
				List.of(new Operation("addNote", MARKUP, LINES, request, null, List.of(response))));

		Document file = InvokerFileAssertions.document(written(model));

		assertThat(values(file, "/invoker/description")).as("the description").containsExactly(MARKUP + LINES);
		assertThat(values(file, "/invoker/hint")).as("the hint").containsExactly(OUTSIDE_ASCII);
		assertThat(values(file, "/invoker/license")).as("the license").containsExactly(LINES);
		assertThat(values(file, "/invoker/tags/tag")).as("the tags").containsExactly(OUTSIDE_ASCII, MARKUP);
		assertThat(values(file, "//item[@name='greeting']")).as("the text of the item").containsExactly(LINES);
		assertThat(values(file, "//operation/@name")).as("the name of the operation").containsExactly(MARKUP);
		assertThat(values(file, "//operation/description")).as("the description of the operation")
			.containsExactly(LINES);
		assertThat(values(file, "//header[@name='X-Note']")).as("the value of the header").containsExactly(MARKUP);
		assertThat(values(file, "//field[@name='world']")).as("the default value of world")
			.containsExactly(OUTSIDE_ASCII);
		assertThat(values(file, "//field[@name='lines']")).as("the default value of lines").containsExactly(LINES);
		assertThat(values(file, "//errorIf/@equals")).as("equals of the error condition").containsExactly(LINES);
		assertThat(values(file, "//errorIf/@contains")).as("contains of the error condition").containsExactly(MARKUP);
	}

	/**
	 * The check refuses each number whose plain text is longer than 1,000 characters, so the plain text of a decimal of
	 * a valid file never passes that limit. The scientific text of the JDK can pass it: {@code 9...9e1} with 998 digits
	 * gives 1,004 characters. The written text must be a text that the check reads, with the same digits and the same
	 * scale.
	 */
	@Test
	void writeGivesATextThatTheCheckReadsAsTheSameNumberWhenADefaultValueHas1000DigitsOrAnExponentOrASign()
			throws IOException {
		String file = InvokerCheckRun.example(PRIORITY_FIELD,
				field("priority", "integer", THOUSAND_DIGITS) + field("wide", "number", "9".repeat(998) + "e1")
						+ field("tiny", "number", "-0." + "0".repeat(40) + "1") + field("thousand", "number", "1E+3")
						+ field("signed", "integer", "+5"));
		Invoker model = InvokerCheckRun.modelOf(file);

		byte[] written = written(model);

		InvokerFileAssertions.assertEqualContent("the file with long numbers", file.getBytes(StandardCharsets.UTF_8),
				written);
		Map<String, BigDecimal> expected = numbersOf(model);
		Map<String, BigDecimal> read = numbersOf(InvokerCheckRun.modelOf(written));
		assertThat(read.keySet()).as("the fields with a number").containsExactlyElementsOf(expected.keySet());
		expected.forEach((name, number) -> assertThat(read.get(name)).as("the default value of %s", name)
			.isEqualTo(number));
	}

	private static byte[] written(Invoker invoker) throws IOException {
		ByteArrayOutputStream file = new ByteArrayOutputStream();
		InvokerXmlWriter.write(invoker, file);
		return file.toByteArray();
	}

	/**
	 * @param path an XPath expression that selects elements or attributes
	 * @return the text of each selected element or the value of each selected attribute, in the order of the file
	 */
	private static List<String> values(Document file, String path) {
		try {
			NodeList nodes = (NodeList) XPathFactory.newInstance().newXPath().evaluate(path, file,
					XPathConstants.NODESET);
			List<String> values = new ArrayList<>();
			for (int i = 0; i < nodes.getLength(); i++) {
				values.add(nodes.item(i).getTextContent());
			}
			return values;
		}
		catch (XPathExpressionException ex) {
			throw new IllegalArgumentException("The XPath expression is not valid: " + path, ex);
		}
	}

	private static String field(String name, String type, String value) {
		return "<field name=\"" + name + "\" type=\"" + type + "\">" + value + "</field>";
	}

	/** The default values of the fields of the body of the second request that are numbers, by their names. */
	private static Map<String, BigDecimal> numbersOf(Invoker model) {
		Map<String, BigDecimal> numbers = new LinkedHashMap<>();
		for (Field field : model.operations().get(1).request().schema().fields()) {
			if (field.value() instanceof BigDecimal number) {
				numbers.put(field.name(), number);
			}
		}
		return numbers;
	}

}
