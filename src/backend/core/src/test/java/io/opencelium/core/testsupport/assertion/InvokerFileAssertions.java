package io.opencelium.core.testsupport.assertion;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.xml.sax.SAXException;
import org.xmlunit.builder.DiffBuilder;
import org.xmlunit.builder.Input;
import org.xmlunit.diff.Comparison;
import org.xmlunit.diff.ComparisonResult;
import org.xmlunit.diff.DefaultNodeMatcher;
import org.xmlunit.diff.Diff;
import org.xmlunit.diff.DifferenceEvaluator;
import org.xmlunit.diff.DifferenceEvaluators;
import org.xmlunit.diff.ElementSelectors;

import io.opencelium.common.invoker.InvokerFormat;
import io.opencelium.common.invoker.ValueType;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The comparison of 2 invoker files by the rules of equal content, with XMLUnit. 2 invoker files have equal content when
 * they differ only in these points:
 * <ol>
 * <li>The comments, the XML declaration and the character encoding.</li>
 * <li>The whitespace between elements, and the form of an empty element.</li>
 * <li>The order of the attributes, and the order of child elements with different names.</li>
 * <li>CDATA sections, entity references and character references that give the same text.</li>
 * <li>The form of a value of the type {@code integer}, {@code number} or {@code boolean}, for example {@code +5} and
 * {@code 5}.</li>
 * </ol>
 * Each other difference counts: an attribute with its default value that 1 file has and the other has not, a text with
 * other spaces or line breaks, and child elements with the same name in another order. A child element is compared
 * with the child element of the other file that has the same name and the same place among the children with that
 * name, so that the order of child elements with different names does not count. The type of a value comes from
 * the description of the format: the text of an element whose description has a typed default value, with the type of
 * its attribute {@value InvokerFormat#TYPE_ATTRIBUTE}. The spaces, tabs and line breaks around such a value are a part
 * of its form.
 */
public final class InvokerFileAssertions {

	private static final InvokerFormat FORMAT = InvokerFormat.version1();

	/** The types whose value has more than 1 form. */
	private static final Set<ValueType> TYPES_WITH_FORMS = Set.of(ValueType.INTEGER, ValueType.NUMBER,
			ValueType.BOOLEAN);

	private static final String DISALLOW_DOCTYPE = "http://apache.org/xml/features/disallow-doctype-decl";

	private InvokerFileAssertions() {
	}

	/**
	 * @param description the name of the compared file in the message of a failure
	 * @param expected    the bytes of the invoker file to compare with
	 * @param actual      the bytes of the invoker file under test
	 */
	public static void assertEqualContent(String description, byte[] expected, byte[] actual) {
		Diff diff = DiffBuilder.compare(Input.fromDocument(document(expected)))
			.withTest(Input.fromDocument(document(actual)))
			.ignoreElementContentWhitespace()
			.withNodeMatcher(new DefaultNodeMatcher(ElementSelectors.byName))
			.withDifferenceEvaluator(DifferenceEvaluators.chain(DifferenceEvaluators.Default, new EqualContent()))
			.checkForSimilar()
			.build();
		List<String> differences = new ArrayList<>();
		diff.getDifferences().forEach(difference -> {
			if (difference.getResult() == ComparisonResult.DIFFERENT) {
				differences.add(difference.toString());
			}
		});
		assertThat(differences).as("the differences of %s from the file by the rules of equal content", description)
			.isEmpty();
	}

	/**
	 * The element tree of an invoker file as the comparison reads it: without comments, and each text of an element as
	 * 1 text node, also when the file gives it in CDATA sections, entity references or character references. The
	 * reader refuses a document type definition and reads no external resource.
	 *
	 * @param file the bytes of a well-formed XML file
	 */
	public static Document document(byte[] file) {
		try {
			DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
			factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
			factory.setFeature(DISALLOW_DOCTYPE, true);
			factory.setXIncludeAware(false);
			factory.setExpandEntityReferences(false);
			factory.setNamespaceAware(false);
			factory.setIgnoringComments(true);
			factory.setCoalescing(true);
			return factory.newDocumentBuilder().parse(new ByteArrayInputStream(file));
		}
		catch (ParserConfigurationException | SAXException | IOException ex) {
			throw new AssertionError("The file is no well-formed XML file.", ex);
		}
	}

	/**
	 * The differences that the rules of equal content permit and XMLUnit counts as different: the version and the
	 * standalone flag of the XML declaration, and another form of a typed value.
	 */
	private static final class EqualContent implements DifferenceEvaluator {

		@Override
		public ComparisonResult evaluate(Comparison comparison, ComparisonResult outcome) {
			if (outcome != ComparisonResult.DIFFERENT) {
				return outcome;
			}
			return switch (comparison.getType()) {
				case XML_VERSION, XML_STANDALONE -> ComparisonResult.SIMILAR;
				case TEXT_VALUE -> sameTypedValue(comparison.getControlDetails().getTarget(),
						comparison.getTestDetails().getTarget()) ? ComparisonResult.SIMILAR : outcome;
				default -> outcome;
			};
		}

		private static boolean sameTypedValue(Node expected, Node actual) {
			Optional<ValueType> type = typeOf(expected);
			if (type.isEmpty() || !type.equals(typeOf(actual))) {
				return false;
			}
			String expectedText = withoutSpacesAround(expected.getNodeValue());
			String actualText = withoutSpacesAround(actual.getNodeValue());
			if (expectedText.equals(actualText)) {
				return true;
			}
			return type.get() != ValueType.BOOLEAN && sameNumber(expectedText, actualText);
		}

		/**
		 * @param text a text node
		 * @return the type of the value when the text is the typed default value of its element and the type has more
		 *         than 1 form; else empty
		 */
		private static Optional<ValueType> typeOf(Node text) {
			if (text == null || !(text.getParentNode() instanceof Element element)
					|| !(element.getParentNode() instanceof Element parent)) {
				return Optional.empty();
			}
			return FORMAT.element(parent.getTagName(), element.getTagName())
				.filter(described -> described.text() == InvokerFormat.TextKind.TYPED)
				.flatMap(described -> ValueType.of(element.getAttribute(InvokerFormat.TYPE_ATTRIBUTE)))
				.filter(TYPES_WITH_FORMS::contains);
		}

		private static boolean sameNumber(String expected, String actual) {
			try {
				return new BigDecimal(expected).compareTo(new BigDecimal(actual)) == 0;
			}
			catch (NumberFormatException notANumber) {
				return false;
			}
		}

		/** The text without the spaces, tabs and line breaks at its start and its end, as the format reads a value. */
		private static String withoutSpacesAround(String text) {
			int start = 0;
			int end = text.length();
			while (start < end && isSpace(text.charAt(start))) {
				start++;
			}
			while (end > start && isSpace(text.charAt(end - 1))) {
				end--;
			}
			return text.substring(start, end);
		}

		private static boolean isSpace(char character) {
			return character == ' ' || character == '\t' || character == '\n' || character == '\r';
		}

	}

}
