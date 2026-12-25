package io.opencelium.core.invoker.legacy;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import io.opencelium.core.invoker.check.InvokerCheckRun;
import io.opencelium.core.invoker.model.InvokerWarning;
import io.opencelium.core.invoker.model.XmlElement;
import io.opencelium.core.testsupport.fixture.LegacyInvokerFiles;
import io.opencelium.execution.testsupport.fixture.HashCodes;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.junit.jupiter.api.Assertions.assertTimeout;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The converter makes an invoker of format version 1 from the invoker part of an old invoker file. {@code name},
 * {@code description} and {@code hint} stay the same elements. Each {@code category_tags/item} becomes a tag, and each
 * {@code requiredData/item} becomes an item of {@code config}, whose {@code visibility} becomes {@code access} with the
 * same value. {@code icon} goes away with the warning {@code icon-removed}, and {@code authType} and the attribute
 * {@code type} of {@code invoker} and of an item go away without a warning. A part that no rule names keeps its name
 * and its value, for example the empty element {@code operations} and an element with a text and an attribute that
 * the invoker format does not know. A result has 100 conversion warnings or less: the first 100 in the order of the
 * file.
 * <p>
 * <code>{a:b}</code> in the text of a private item gives the computed item {@code <name>Basic} with
 * {@code encode="base64"} and the text <code>{a}:{b}</code>, before the old item, and in the old item
 * <code>{a:b}</code> becomes <code>{&lt;name&gt;Basic}</code>. A new item name in use gets {@code _} and the lowest
 * available number, from 2, for each new item of the file.
 * <p>
 * Each test compares the converted element tree with the element tree of the expected file of format version 1 by
 * the rules of equal content: the order of the attributes and the order of child elements with different names do not
 * count, and the order of child elements with the same name counts. A warning has the line number and the element path
 * of its old part, and each converted element has the line number of its old part. Many items whose names have 1 hash
 * code do not make the conversion slow.
 */
class InvokerPartConversionTest {

	private static final String OLD_ROOT = "<invoker>";

	/** The public item that each old file of a rule has, so that its converted invoker has a config. */
	private static final String URL_ITEM = "    <item name=\"url\" visibility=\"public\"/>\n";

	private static final String URL_ITEM_CONVERTED = "    <item name=\"url\" access=\"public\"/>\n";

	/** A public and a protected item, which the text <code>{username:password}</code> names. */
	private static final String CREDENTIAL_ITEMS = "    <item name=\"username\" visibility=\"public\"/>\n"
			+ "    <item name=\"password\" visibility=\"protected\"/>\n";

	private static final String CREDENTIAL_ITEMS_CONVERTED = "    <item name=\"username\" access=\"public\"/>\n"
			+ "    <item name=\"password\" access=\"protected\"/>\n";

	/** A size limit of the XML form that no conversion of a test file passes. */
	private static final long NO_LIMIT = Long.MAX_VALUE;

	/** The number of pairs <code>{a:b}</code> in the text of 1 item for the time bound of the names. */
	private static final int PAIRS = 50_000;

	/**
	 * The private item {@code token} with <code>{u:p}</code> 3 times. Its pairs add 95 bytes to the XML form:
	 * {@code tokenBasic} (10) + <code>{u}:{p}</code> (7) + <code>{tokenBasic}</code> (12) = 29 for the pair 1, and
	 * 12 + 7 + 14 = 33 for each of the pairs 2 and 3, with {@code tokenBasic_2} and {@code tokenBasic_3}.
	 */
	private static final String THREE_PAIRS = oldFile(OLD_ROOT, "",
			"    <item name=\"token\" visibility=\"private\">{u:p} {u:p} {u:p}</item>\n");

	/**
	 * A private item with a name of 1,000 characters and <code>{u:p}</code> 20 times. The name of a computed item
	 * has 1,005 characters for the pair 1, 1,007 for the pairs 2 to 9 and 1,008 for the pairs 10 to 20, and each pair
	 * adds 2 times its name and 9 bytes: 2,019 + 8 × 2,023 + 11 × 2,025 = 40,478 bytes.
	 */
	private static final String LONG_NAME_PAIRS = oldFile(OLD_ROOT, "", "    <item name=\"" + "n".repeat(1_000)
			+ "\" visibility=\"private\">" + "{u:p}".repeat(20) + "</item>\n");

	private final LegacyInvokerConverter converter = new LegacyInvokerConverter();

	@ParameterizedTest(name = "{0}")
	@MethodSource("invokerPartRules")
	void convertGivesTheConvertedPartWhenTheOldFileHasAnInvokerPartWithARule(String rule, String oldFile,
			String convertedFile) {
		Conversion conversion = convert(oldFile);

		assertThat(Node.of(conversion.invoker())).as("the converted invoker")
			.isEqualTo(Node.of(InvokerCheckRun.treeOf(convertedFile)));
	}

	static Stream<Arguments> invokerPartRules() {
		return Stream.of(
				arguments("name, description and hint",
						oldFile(OLD_ROOT,
								"  <description>The service desk</description>\n"
										+ "  <hint>Ask the admin for an API key.</hint>\n",
								URL_ITEM),
						convertedFile("  <description>The service desk</description>\n"
								+ "  <hint>Ask the admin for an API key.</hint>\n", URL_ITEM_CONVERTED)),
				arguments("category_tags/item",
						oldFile(OLD_ROOT,
								"  <category_tags>\n    <item>Service Desk</item>\n    <item>CRM</item>\n"
										+ "  </category_tags>\n",
								URL_ITEM),
						convertedFile("  <tags>\n    <tag>Service Desk</tag>\n    <tag>CRM</tag>\n  </tags>\n",
								URL_ITEM_CONVERTED)),
				arguments("requiredData/item with each visibility",
						oldFile(OLD_ROOT, "",
								"    <item name=\"url\" visibility=\"public\">https://desk.example.com</item>\n"
										+ "    <item name=\"apiKey\" visibility=\"protected\"/>\n"
										+ "    <item name=\"tokenUrl\" visibility=\"private\">{url}/token</item>\n"),
						convertedFile("",
								"    <item name=\"url\" access=\"public\">https://desk.example.com</item>\n"
										+ "    <item name=\"apiKey\" access=\"protected\"/>\n"
										+ "    <item name=\"tokenUrl\" access=\"private\">{url}/token</item>\n")),
				arguments("icon", oldFile(OLD_ROOT, "  <icon>desk.png</icon>\n", URL_ITEM),
						convertedFile("", URL_ITEM_CONVERTED)),
				arguments("authType", oldFile(OLD_ROOT, "  <authType>basic</authType>\n", URL_ITEM),
						convertedFile("", URL_ITEM_CONVERTED)),
				arguments("the attribute type of invoker", oldFile("<invoker type=\"cloud\">", "", URL_ITEM),
						convertedFile("", URL_ITEM_CONVERTED)),
				arguments("the attribute type of an item",
						oldFile(OLD_ROOT, "", "    <item name=\"url\" type=\"string\" visibility=\"public\"/>\n"),
						convertedFile("", URL_ITEM_CONVERTED)),
				arguments("visibility and access of an item, the first in the file wins",
						oldFile(OLD_ROOT, "", "    <item name=\"url\" visibility=\"public\" access=\"private\"/>\n"),
						convertedFile("", URL_ITEM_CONVERTED)),
				arguments("{a:b} with more text in a private item",
						oldFile(OLD_ROOT, "", CREDENTIAL_ITEMS
								+ "    <item name=\"token\" visibility=\"private\">Basic {username:password}</item>\n"),
						convertedFile("", CREDENTIAL_ITEMS_CONVERTED
								+ "    <item name=\"tokenBasic\" access=\"private\" encode=\"base64\">"
								+ "{username}:{password}</item>\n"
								+ "    <item name=\"token\" access=\"private\">Basic {tokenBasic}</item>\n")),
				arguments("{a:b} as the whole text of a private item",
						oldFile(OLD_ROOT, "", CREDENTIAL_ITEMS
								+ "    <item name=\"token\" visibility=\"private\">{username:password}</item>\n"),
						convertedFile("", CREDENTIAL_ITEMS_CONVERTED
								+ "    <item name=\"tokenBasic\" access=\"private\" encode=\"base64\">"
								+ "{username}:{password}</item>\n"
								+ "    <item name=\"token\" access=\"private\">{tokenBasic}</item>\n")),
				arguments("an element with a text and an attribute that no rule names",
						oldFile(OLD_ROOT, "  <vendor region=\"eu\">Example Corp</vendor>\n", URL_ITEM),
						convertedFile("  <vendor region=\"eu\">Example Corp</vendor>\n", URL_ITEM_CONVERTED)),
				arguments("each invoker part", LegacyInvokerFiles.invokerPart(""),
						LegacyInvokerFiles.invokerPartConverted("")));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("itemNamesInUse")
	void convertGivesTheNewItemTheNameWithTheLowestAvailableNumberWhenItsNameIsInUse(String inUse, String oldFile,
			String convertedFile) {
		Conversion conversion = convert(oldFile);

		assertThat(Node.of(conversion.invoker())).as("the converted invoker")
			.isEqualTo(Node.of(InvokerCheckRun.treeOf(convertedFile)));
	}

	static Stream<Arguments> itemNamesInUse() {
		String token = "    <item name=\"token\" visibility=\"private\">Basic {username:password}</item>\n";
		return Stream.of(
				arguments("tokenBasic",
						oldFile(OLD_ROOT, "", CREDENTIAL_ITEMS + token
								+ "    <item name=\"tokenBasic\" visibility=\"public\"/>\n"),
						convertedFile("", CREDENTIAL_ITEMS_CONVERTED + basicItem("tokenBasic_2")
								+ "    <item name=\"tokenBasic\" access=\"public\"/>\n")),
				arguments("tokenBasic and tokenBasic_2",
						oldFile(OLD_ROOT, "", "    <item name=\"tokenBasic\" visibility=\"public\"/>\n"
								+ CREDENTIAL_ITEMS + token
								+ "    <item name=\"tokenBasic_2\" visibility=\"public\"/>\n"),
						convertedFile("", "    <item name=\"tokenBasic\" access=\"public\"/>\n"
								+ CREDENTIAL_ITEMS_CONVERTED + basicItem("tokenBasic_3")
								+ "    <item name=\"tokenBasic_2\" access=\"public\"/>\n")),
				arguments("tokenBasic and tokenBasic_3",
						oldFile(OLD_ROOT, "", CREDENTIAL_ITEMS + token
								+ "    <item name=\"tokenBasic\" visibility=\"public\"/>\n"
								+ "    <item name=\"tokenBasic_3\" visibility=\"public\"/>\n"),
						convertedFile("", CREDENTIAL_ITEMS_CONVERTED + basicItem("tokenBasic_2")
								+ "    <item name=\"tokenBasic\" access=\"public\"/>\n"
								+ "    <item name=\"tokenBasic_3\" access=\"public\"/>\n")),
				arguments("tokenBasic for the item token, and sessionBasic and sessionBasic_2 for the item session",
						oldFile(OLD_ROOT, "", CREDENTIAL_ITEMS + token
								+ "    <item name=\"session\" visibility=\"private\">{username:password}</item>\n"
								+ "    <item name=\"tokenBasic\" visibility=\"public\"/>\n"
								+ "    <item name=\"sessionBasic\" visibility=\"public\"/>\n"
								+ "    <item name=\"sessionBasic_2\" visibility=\"public\"/>\n"),
						convertedFile("", CREDENTIAL_ITEMS_CONVERTED + basicItem("tokenBasic_2")
								+ "    <item name=\"sessionBasic_3\" access=\"private\" encode=\"base64\">"
								+ "{username}:{password}</item>\n"
								+ "    <item name=\"session\" access=\"private\">{sessionBasic_3}</item>\n"
								+ "    <item name=\"tokenBasic\" access=\"public\"/>\n"
								+ "    <item name=\"sessionBasic\" access=\"public\"/>\n"
								+ "    <item name=\"sessionBasic_2\" access=\"public\"/>\n")),
				arguments("tokenBasic for the second pair {a:b} of the same text",
						oldFile(OLD_ROOT, "", CREDENTIAL_ITEMS + "    <item name=\"token\" visibility=\"private\">"
								+ "{username:password} and {username:password}</item>\n"),
						convertedFile("", CREDENTIAL_ITEMS_CONVERTED
								+ "    <item name=\"tokenBasic\" access=\"private\" encode=\"base64\">"
								+ "{username}:{password}</item>\n"
								+ "    <item name=\"tokenBasic_2\" access=\"private\" encode=\"base64\">"
								+ "{username}:{password}</item>\n"
								+ "    <item name=\"token\" access=\"private\">{tokenBasic} and {tokenBasic_2}</item>\n")));
	}

	/**
	 * Each pair <code>{a:b}</code> gives its own computed item, so 1 text with {@value #PAIRS} pairs gives the items
	 * {@code tokenBasic} to {@code tokenBasic_50000}. A search for a free name that starts again at 2 for each pair
	 * costs about {@value #PAIRS}²/2 tries: more than 20 s on the machine where the test was written, and the
	 * conversion of {@value #PAIRS} pairs without it takes about 0.1 s. The bound of 5 s excludes the read of the file.
	 */
	@Test
	void convertGivesEachPairItsComputedItemWithinFiveSecondsWhenOneTextHas50000Pairs() {
		XmlElement oldRoot = InvokerCheckRun.treeOf(oldFile(OLD_ROOT, "", CREDENTIAL_ITEMS
				+ "    <item name=\"token\" visibility=\"private\">" + "{username:password}".repeat(PAIRS) + "</item>\n"));

		Conversion conversion = assertTimeout(Duration.ofSeconds(5), () -> converter.convert(oldRoot, NO_LIMIT));

		List<XmlElement> items = conversion.invoker().child("config").children("item");
		assertThat(items).as("the items of the config").hasSize(2 + PAIRS + 1);
		assertThat(items.get(items.size() - 2).attribute("name")).as("the name of the last computed item")
			.isEqualTo("tokenBasic_50000");
		assertThat(items.getLast().attribute("name")).as("the name of the last item").isEqualTo("token");
	}

	/**
	 * The counting rule of the size limit: for each pair <code>{a:b}</code> of the file, the count adds the bytes in
	 * UTF-8 of the name of the computed item, of its text <code>{a}:{b}</code>, and of the placeholder
	 * <code>{name}</code> that replaces the pair in the old item. The conversion is too large when the count is larger
	 * than the limit. The XML form of the converted invoker holds each counted part, so the count is never larger than
	 * the XML form. The count of each file is in the Javadoc of its constant.
	 */
	@ParameterizedTest(name = "{0}")
	@MethodSource("passedSizeLimits")
	void convertGivesATooLargeConversionWhenTheBytesThatItAddsPassTheLimit(String limit, String oldFile,
			long maxXmlBytes) {
		Conversion conversion = converter.convert(InvokerCheckRun.treeOf(oldFile), maxXmlBytes);

		assertThat(conversion.tooLarge()).as("the conversion is too large").isTrue();
	}

	static Stream<Arguments> passedSizeLimits() {
		return Stream.of(arguments("a name of 1,000 characters, 20 pairs and the limit 10,000", LONG_NAME_PAIRS, 10_000),
				arguments("a name of 1,000 characters, 20 pairs and the limit 40,477", LONG_NAME_PAIRS, 40_477),
				arguments("token, 3 pairs and the limit 94", THREE_PAIRS, 94));
	}

	/** The count of the bytes that the conversion adds is exactly the limit, so the conversion is not too large. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("keptSizeLimits")
	void convertGivesTheConvertedInvokerWhenTheBytesThatItAddsAreTheLimit(String limit, String oldFile,
			long maxXmlBytes, int items) {
		Conversion conversion = converter.convert(InvokerCheckRun.treeOf(oldFile), maxXmlBytes);

		assertThat(conversion.tooLarge()).as("the conversion is too large").isFalse();
		assertThat(conversion.invoker().child("config").children("item")).as("the items of the config")
			.hasSize(items);
	}

	/**
	 * A conversion that stops at its size limit gives no warning, also for an old part before the stop, so the result
	 * does not depend on the order of the file. The icon on the line {@value LegacyInvokerFiles#ICON_LINE} comes before
	 * the item {@code token}, whose pair <code>{username:password}</code> adds 43 bytes.
	 */
	@Test
	void convertGivesNoWarningWhenTheConversionStopsAtItsSizeLimit() {
		Conversion conversion = converter.convert(InvokerCheckRun.treeOf(LegacyInvokerFiles.invokerPart("")), 42);

		assertThat(conversion.tooLarge()).as("the conversion is too large").isTrue();
		assertThat(conversion.warnings()).as("the conversion warnings").isEmpty();
	}

	static Stream<Arguments> keptSizeLimits() {
		return Stream.of(
				arguments("a name of 1,000 characters, 20 pairs and the limit 40,478", LONG_NAME_PAIRS, 40_478, 21),
				arguments("token, 3 pairs and the limit 95", THREE_PAIRS, 95, 4));
	}

	@Test
	void convertGivesIconRemovedWithTheLineAndThePathOfTheOldIconWhenTheOldFileHasAnIcon() {
		Conversion conversion = convert(LegacyInvokerFiles.invokerPart(""));

		assertThat(conversion.warnings()).as("the conversion warnings")
			.extracting(InvokerWarning::line, InvokerWarning::path, warning -> warning.code().code())
			.containsExactly(tuple(LegacyInvokerFiles.ICON_LINE, "/invoker/icon", "icon-removed"));
	}

	/**
	 * The XML reader accepts a repeated element, so the old file can have 101 icons, on the lines 3 to 103, and each
	 * gives the warning {@code icon-removed}. The result keeps the first 100, in the order of the file.
	 */
	@Test
	void convertGivesTheFirst100WarningsInTheOrderOfTheFileWhenTheOldFileHas101PartsWithAWarning() {
		String oldFile = oldFile(OLD_ROOT, "  <icon>desk.png</icon>\n".repeat(101), URL_ITEM);

		Conversion conversion = convert(oldFile);

		assertThat(conversion.warnings()).as("the conversion warnings")
			.extracting(InvokerWarning::line, warning -> warning.code().code())
			.containsExactlyElementsOf(
					IntStream.rangeClosed(3, 102).mapToObj(line -> tuple(line, "icon-removed")).toList());
	}

	/**
	 * The file has each part of the invoker whose rule names no warning: {@code authType}, the attribute {@code type}
	 * of {@code invoker} and of an item, tags, items of each visibility, <code>{a:b}</code> and a new item name in use.
	 */
	@Test
	void convertGivesNoWarningWhenNoOldPartHasARuleWithAWarning() {
		String oldFile = oldFile("<invoker type=\"cloud\">",
				"  <description>The service desk</description>\n  <hint>Ask the admin for an API key.</hint>\n"
						+ "  <authType>basic</authType>\n"
						+ "  <category_tags>\n    <item>CRM</item>\n  </category_tags>\n",
				"    <item name=\"username\" type=\"string\" visibility=\"public\"/>\n"
						+ "    <item name=\"password\" type=\"string\" visibility=\"protected\"/>\n"
						+ "    <item name=\"token\" type=\"string\" visibility=\"private\">"
						+ "Basic {username:password}</item>\n"
						+ "    <item name=\"tokenBasic\" type=\"string\" visibility=\"public\"/>\n");

		Conversion conversion = convert(oldFile);

		assertThat(conversion.warnings()).as("the conversion warnings").isEmpty();
	}

	/**
	 * The lines of the file of {@link LegacyInvokerFiles#invokerPart(String)}: the root element on the line 1, the
	 * name, the description and the hint on the lines 2 to 4, {@code category_tags} on the line 7 with its items on
	 * the lines 8 and 9, {@code requiredData} on the line 11 with its items on the lines 12 to 15, and
	 * {@code operations} on the line 17. The computed item {@code tokenBasic} comes from the item {@code token} on the
	 * line 15.
	 */
	@Test
	void convertGivesEachConvertedElementTheLineOfItsOldPartWhenTheOldFileHasEachInvokerPart() {
		XmlElement invoker = convert(LegacyInvokerFiles.invokerPart("")).invoker();

		assertThat(invoker.line()).as("the line of the root element").isEqualTo(1);
		assertThat(invoker.child("name").line()).as("the line of the name").isEqualTo(2);
		assertThat(invoker.child("description").line()).as("the line of the description").isEqualTo(3);
		assertThat(invoker.child("hint").line()).as("the line of the hint").isEqualTo(4);
		assertThat(invoker.child("tags").line()).as("the line of the tags").isEqualTo(7);
		assertThat(invoker.child("tags").children("tag")).as("the tags")
			.extracting(XmlElement::line)
			.containsExactly(8, 9);
		assertThat(invoker.child("config").line()).as("the line of the config").isEqualTo(11);
		assertThat(invoker.child("config").children("item")).as("the items of the config")
			.extracting(item -> item.attribute("name"), XmlElement::line)
			.containsExactly(tuple("url", 12), tuple("username", 13), tuple("password", 14),
					tuple("tokenBasic", 15), tuple("token", 15));
		assertThat(invoker.child("operations").line()).as("the line of the operations").isEqualTo(17);
	}

	@Test
	void convertEndsInAShortTimeWhenManyItemsHaveOneHashCode() {
		String items = HashCodes.textsWithOneHashCode(131_072)
			.map(name -> "    <item name=\"" + name + "\" visibility=\"public\"/>\n")
			.collect(Collectors.joining());
		XmlElement oldRoot = InvokerCheckRun.treeOf(oldFile(OLD_ROOT, "", items));

		Conversion conversion = assertTimeoutPreemptively(Duration.ofSeconds(5),
				() -> converter.convert(oldRoot, NO_LIMIT));

		assertThat(conversion.invoker().child("config").children("item")).as("the items of the config")
			.hasSize(131_072);
	}

	/** @return the conversion of the old file without a size limit */
	private Conversion convert(String oldFile) {
		return converter.convert(InvokerCheckRun.treeOf(oldFile), NO_LIMIT);
	}

	/**
	 * @param root  the start tag of the root element, without the attribute {@code formatVersion}
	 * @param parts the lines of the parts between the name and {@code requiredData}
	 * @param items the lines of the items of {@code requiredData}
	 * @return an old file with the name {@code Legacy Desk}, the parts, the items and an empty {@code operations}
	 */
	private static String oldFile(String root, String parts, String items) {
		return root + "\n  <name>Legacy Desk</name>\n" + parts + "  <requiredData>\n" + items
				+ "  </requiredData>\n  <operations/>\n</invoker>\n";
	}

	/**
	 * @param parts the lines of the parts between the name and {@code config}
	 * @param items the lines of the items of {@code config}
	 * @return a file of format version 1 with the name {@code Legacy Desk}, the parts, the items and an empty
	 *         {@code operations}
	 */
	private static String convertedFile(String parts, String items) {
		return "<invoker formatVersion=\"1\">\n  <name>Legacy Desk</name>\n" + parts + "  <config>\n" + items
				+ "  </config>\n  <operations/>\n</invoker>\n";
	}

	/**
	 * @return the computed item with the name for <code>{username:password}</code>, followed by the item
	 *         {@code token} whose text names it
	 */
	private static String basicItem(String name) {
		return "    <item name=\"" + name + "\" access=\"private\" encode=\"base64\">{username}:{password}</item>\n"
				+ "    <item name=\"token\" access=\"private\">Basic {" + name + "}</item>\n";
	}

	/**
	 * An element as the rules of equal content compare it: the attributes without their order, and the child elements
	 * by their name, each name with its child elements in the order of the file.
	 *
	 * @param name       the name of the element
	 * @param attributes the value of each attribute by its name
	 * @param text       the text of the element; empty when it has none
	 * @param children   the child elements by their name
	 */
	private record Node(String name, Map<String, String> attributes, String text, Map<String, List<Node>> children) {

		static Node of(XmlElement element) {
			Map<String, String> attributes = new TreeMap<>();
			for (int i = 0; i < element.attributeCount(); i++) {
				attributes.put(element.attributeName(i), element.attributeValue(i));
			}
			Map<String, List<Node>> children = new TreeMap<>();
			for (XmlElement child : element.children()) {
				children.computeIfAbsent(child.name(), childName -> new ArrayList<>()).add(of(child));
			}
			return new Node(element.name(), attributes, element.text(), children);
		}

	}

}
