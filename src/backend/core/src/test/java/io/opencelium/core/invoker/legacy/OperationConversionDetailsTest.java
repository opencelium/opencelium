package io.opencelium.core.invoker.legacy;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Collections;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.core.invoker.check.InvokerCheckRun;
import io.opencelium.core.invoker.check.InvokerCheckService;
import io.opencelium.core.invoker.model.CheckError;
import io.opencelium.core.invoker.model.CheckResult;
import io.opencelium.core.invoker.model.InvokerConfig;
import io.opencelium.core.invoker.model.InvokerWarning;
import io.opencelium.core.invoker.model.XmlElement;
import io.opencelium.core.settings.SettingReader;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.junit.jupiter.api.Assertions.assertTimeout;
import static org.junit.jupiter.params.provider.Arguments.arguments;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;

/**
 * The conversion of the parts of an old operation that the rules of the operations do not name one by one:
 * <ul>
 * <li>A reference <code>%{...}</code> that names no {@code body} and no {@code header} of an operation of the file is no
 * step reference: the text of the item stays, and no operation becomes an authentication step. A pair
 * <code>{a:b}</code> in it follows the pair rule of the items. When 2 operations have the name of a reference, the
 * first one is the authentication step.</li>
 * <li>A path parameter that the path names 2 times is 1 parameter, and 1 endpoint gives 1 warning
 * {@code path-parameter-renamed}, also for 2 renamed names.</li>
 * <li>A header that no request can have stays as it is, so that the check names it.</li>
 * <li>An attribute of {@code success} or {@code fail} other than {@code status}, and their text, stay on the response,
 * so that the check names them.</li>
 * <li>The IDs of long names that repeat are different, at most 100 characters long, and found in a time that grows
 * with the number of operations and not with its square.</li>
 * </ul>
 * The tests read the converted element tree of the converter. The tests of a warning and of an error read the check
 * result, because both reach the HTTP client through the check.
 */
class OperationConversionDetailsTest {

	/** The check with the size limit of 1 MB, so that the converted invoker of each test file is below it. */
	private static final InvokerCheckService CHECK = InvokerCheckRun.checkService(oneMegabyte());

	/** A size limit of the XML form that no conversion of a test file passes. */
	private static final long NO_LIMIT = Long.MAX_VALUE;

	/** The public item {@code url}, on the line 4 of each old file; the endpoints start with its placeholder. */
	private static final String URL_ITEM = "    <item name=\"url\" type=\"string\" visibility=\"public\"/>\n";

	private static final String LOGIN = oldOperation("login", "POST", "{url}/api/session");

	private static final String GET_VM = oldOperation("GetVM", "GET", "{url}/api/vcenter/vm");

	/** The first 97 characters of each long operation name. */
	private static final String SHARED_START = "v".repeat(97);

	/**
	 * The number of different long operation names in the file of the time bound; each name has 2 operations. A search
	 * that starts at {@code _2} again for each name needs about 1.25 × 10⁹ tries for this number.
	 */
	private static final int LONG_NAMES = 50_000;

	private static final int ENCODED_NAMES = 2_000;

	/**
	 * Between the bytes of {@value #ENCODED_NAMES} parameter elements with the name {@code %C3%A4} (33 bytes each) and
	 * with its decoded name (29 bytes each).
	 */
	private static final long ENCODED_NAMES_LIMIT = 62_000;

	/** The characters of the last 3 characters of a long operation name: 62³ = 238,328 different endings. */
	private static final String NAME_END_CHARACTERS = "0123456789abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ";

	private final LegacyInvokerConverter converter = new LegacyInvokerConverter();

	/**
	 * {@code nope} is the name of no operation, and {@code query} is neither {@code body} nor {@code header}, so the
	 * text is no step reference of the old format.
	 */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "%{nope.body.token}", "%{login.query.token}" })
	void convertKeepsTheTextOfTheItemAndTheOperationsWhenTheReferenceNamesNoBodyAndNoHeaderOfAnOperation(String text) {
		XmlElement invoker = convert(oldFile(privateItem("token", text), LOGIN + GET_VM));

		assertThat(item(invoker, "token").text()).as("the text of the item").isEqualTo(text);
		assertThat(invoker.child("authentication")).as("the authentication steps").isNull();
		assertThat(operations(invoker)).as("the IDs of the operations")
			.extracting(operation -> operation.attribute("id"))
			.containsExactly("login", "GetVM");
	}

	/**
	 * The file has no operation {@code user}, so <code>%{user:pass}</code> is no reference, and its pair
	 * <code>{user:pass}</code> gives the computed item {@code tokenBasic}.
	 */
	@Test
	void convertGivesTheComputedItemOfThePairWhenTheReferenceHasAPairAndNamesNoOperation() {
		XmlElement invoker = convert(oldFile("    <item name=\"user\" type=\"string\" visibility=\"public\"/>\n"
				+ "    <item name=\"pass\" type=\"string\" visibility=\"protected\"/>\n"
				+ privateItem("token", "%{user:pass}"), GET_VM));

		XmlElement basic = item(invoker, "tokenBasic");
		assertThat(basic.text()).as("the text of the computed item").isEqualTo("{user}:{pass}");
		assertThat(basic.attribute("access")).as("the access of the computed item").isEqualTo("private");
		assertThat(basic.attribute("encode")).as("the encoding of the computed item").isEqualTo("base64");
		assertThat(item(invoker, "token").text()).as("the text of the item").isEqualTo("%{tokenBasic}");
		assertThat(invoker.child("authentication")).as("the authentication steps").isNull();
	}

	/** The first operation {@code login} has the URL of the session, and the second the URL of another resource. */
	@Test
	void convertMakesTheFirstOperationTheStepWhenTwoOperationsHaveTheNameOfTheReference() {
		XmlElement invoker = convert(oldFile(privateItem("token", "%{login.body.token}"),
				LOGIN + oldOperation("login", "GET", "{url}/api/login")));

		assertThat(item(invoker, "token").text()).as("the text of the item").isEqualTo("{#login.body.$.token}");
		assertThat(invoker.child("authentication")).as("the element authentication").isNotNull();
		assertThat(invoker.child("authentication").children("operation")).as("the authentication steps")
			.extracting(step -> step.attribute("id"), step -> step.attribute("name"),
					step -> step.child("request").attribute("url"))
			.containsExactly(tuple("login", "login", "{url}/api/session"));
		assertThat(operations(invoker)).as("the operations")
			.extracting(operation -> operation.attribute("id"), operation -> operation.attribute("name"),
					operation -> operation.child("request").attribute("url"))
			.containsExactly(tuple("login_2", "login", "{url}/api/login"));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("queryValues")
	void convertGivesTheQueryParameterItsDefaultValueWhenTheQueryValueHasARule(String rule, String value,
			String defaultValue) {
		XmlElement invoker = convert(oldFile("", oldOperation("GetVM", "GET", "{url}/api/vm?q=" + value)));

		assertThat(params(operations(invoker).getFirst())).as("the parameters of the request")
			.extracting(param -> param.attribute("name"), param -> param.attribute("in"), XmlElement::text)
			.containsExactly(tuple("q", "query", defaultValue));
	}

	static Stream<Arguments> queryValues() {
		return Stream.of(arguments("a plus sign", "a+b", "a+b"),
				arguments("an encoded plus sign", "a%2Bb", "a+b"),
				arguments("a percent sign at the end", "100%", "100%"),
				arguments("a percent sign before no hexadecimal digits", "%zz", "%zz"),
				arguments("an encoded placeholder of an item", "%7Burl%7D", "\\{url}"),
				arguments("a placeholder of an item", "{url}", "{url}"),
				arguments("an encoded opening brace without a closing brace", "%7Bx", "\\{x"),
				arguments("an encoded NUL character", "a%00b", "a%00b"),
				arguments("an encoded control character", "%1F", "%1F"),
				arguments("an encoded U+FFFF", "%EF%BF%BF", "%EF%BF%BF"),
				arguments("an encoded character in UTF-8", "M%C3%A4rz", "M\u00e4rz"),
				arguments("an encoded character in ISO-8859-1", "M%E4rz", "M%E4rz"),
				arguments("a UTF-8 character without its last byte", "a%C3", "a%C3"),
				arguments("an encoded U+FFFD", "%EF%BF%BD", "%EF%BF%BD"));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("queryNames")
	void convertGivesTheQueryParameterItsNameWhenTheQueryNameHasARule(String rule, String oldName, String name) {
		XmlElement invoker = convert(oldFile("", oldOperation("GetVM", "GET", "{url}/api/vm?" + oldName + "=1")));

		assertThat(params(operations(invoker).getFirst())).as("the parameters of the request")
			.extracting(param -> param.attribute("name"), param -> param.attribute("in"), XmlElement::text)
			.containsExactly(tuple(name, "query", "1"));
	}

	static Stream<Arguments> queryNames() {
		return Stream.of(arguments("an encoded dollar sign", "%24filter", "$filter"),
				arguments("encoded square brackets", "filter%5Bname%5D", "filter[name]"),
				arguments("an encoded equals sign", "a%3Db", "a=b"),
				arguments("an encoded character in UTF-8", "M%C3%A4rz", "M\u00e4rz"),
				arguments("a plus sign", "a+b", "a+b"),
				arguments("an encoded plus sign", "a%2Bb", "a+b"),
				arguments("a percent sign before no hexadecimal digits", "%24a%zz", "%24a%zz"),
				arguments("an encoded NUL character", "a%00b", "a%00b"),
				arguments("an encoded character in ISO-8859-1", "M%E4rz", "M%E4rz"),
				arguments("a placeholder of an item", "{url}", "{url}"),
				arguments("an encoded placeholder of an item", "%7Burl%7D", "{url}"),
				arguments("an encoded opening brace without a closing brace", "%7Bx", "{x"));
	}

	@Test
	void convertGivesEachQueryParameterInTheOldOrderWhenTheirDecodedNamesAreEqual() {
		XmlElement invoker = convert(
				oldFile("", oldOperation("GetVM", "GET", "{url}/api/vm?%24filter=a&amp;top=1&amp;$filter=b")));

		assertThat(params(operations(invoker).getFirst())).as("the parameters of the request")
			.extracting(param -> param.attribute("name"), XmlElement::text)
			.containsExactly(tuple("$filter", "a"), tuple("top", "1"), tuple("$filter", "b"));
	}

	@Test
	void checkGivesDuplicateValueWhenTheDecodedNamesOfTwoQueryParametersAreEqual() {
		CheckResult result = check(oldFile("", oldOperation("GetVM", "GET", "{url}/api/vm?%24filter=a&amp;$filter=b")));

		assertThat(result.errors()).as("the errors")
			.extracting(CheckError::line, CheckError::path, error -> error.code().code())
			.containsExactly(
					tuple(10, "/invoker/operations/operation[1]/request/params/param[2]/@name", "duplicate-value"));
	}

	@Test
	void convertCountsTheDecodedNamesWhenTheEncodedNamesPassTheSizeLimit() {
		String pairs = String.join("&amp;", Collections.nCopies(ENCODED_NAMES, "%C3%A4"));
		XmlElement oldRoot = InvokerCheckRun.treeOf(oldFile("", oldOperation("GetVM", "GET", "{url}/api/vm?" + pairs)));

		Conversion conversion = converter.convert(oldRoot, ENCODED_NAMES_LIMIT);

		assertThat(conversion.tooLarge()).as("the conversion is too large").isFalse();
		assertThat(params(operations(conversion.invoker()).getFirst())).as("the parameters of the request")
			.hasSize(ENCODED_NAMES);
	}

	@Test
	void convertGivesNoParameterForAQueryPairWhenThePairHasNoName() {
		XmlElement invoker = convert(oldFile("", oldOperation("GetVM", "GET", "{url}/api/vm?=x&amp;a=1")));

		XmlElement request = operations(invoker).getFirst().child("request");
		assertThat(request.attribute("url")).as("the URL").isEqualTo("{url}/api/vm");
		assertThat(params(operations(invoker).getFirst())).as("the parameters of the request")
			.extracting(param -> param.attribute("name"), param -> param.attribute("in"), XmlElement::text)
			.containsExactly(tuple("a", "query", "1"));
	}

	@Test
	void convertGivesOnePathParameterWhenThePathNamesItTwoTimes() {
		XmlElement invoker = convert(oldFile("", oldOperation("CopyVM", "POST", "{url}/vm/{VM}/copy/{VM}")));

		XmlElement operation = operations(invoker).getFirst();
		assertThat(operation.child("request").attribute("url")).as("the URL").isEqualTo("{url}/vm/:VM/copy/:VM");
		assertThat(params(operation)).as("the parameters of the request")
			.extracting(param -> param.attribute("name"), param -> param.attribute("in"))
			.containsExactly(tuple("VM", "path"));
	}

	/**
	 * The endpoint on the line 10 has 2 path parameter names with a hyphen. The warning names the old endpoint, so 1
	 * warning tells all that the HTTP client can learn from it.
	 */
	@Test
	void checkGivesOnePathParameterRenamedWhenTwoPathParameterNamesOfOneEndpointAreRenamed() {
		CheckResult result = check(oldFile("", oldOperation("GetVMDisk", "GET", "{url}/vm/{VM-ID}/disk/{DISK-ID}")));

		assertThat(result.warnings()).as("the conversion warnings")
			.extracting(InvokerWarning::line, InvokerWarning::path, warning -> warning.code().code())
			.containsExactly(tuple(10, "/invoker/operations/operation[1]/request/endpoint", "path-parameter-renamed"));
	}

	/** The header is on the line 11, below the endpoint. Its text is on its own line, so it has 2 line breaks. */
	@Test
	void checkGivesTheErrorsOfTheHeaderWhenAnOldRequestHasAHeaderThatNoRequestCanHave() {
		String operation = oldOperation("GetVM", "GET", "{url}/api/vcenter/vm").replace("      </request>\n",
				"        <header><item name=\"X Team\">\n          support\n        </item></header>\n      </request>\n");

		CheckResult result = check(oldFile("", operation));

		String header = "/invoker/operations/operation[1]/request/headers/header[1]";
		assertThat(result.errors()).as("the errors")
			.extracting(CheckError::line, CheckError::path, error -> error.code().code())
			.containsExactly(tuple(11, header + "/@name", "invalid-header-name"),
					tuple(11, header, "invalid-header-value"));
	}

	/**
	 * The invoker format has no attribute {@code kind} of a response and no text of a response. The converter does not
	 * drop them without a word: they stay on the response, and the check names them.
	 */
	@Test
	void convertKeepsTheOtherAttributesAndTheTextOfSuccessAndFailOnTheResponses() {
		XmlElement invoker = convert(oldFile("", oldOperation("GetVM", "GET", "{url}/api/vcenter/vm",
				"<success status=\"200\" kind=\"raw\"/>", "<fail status=\"401\">denied</fail>")));

		assertThat(operations(invoker).getFirst().child("responses").children("response")).as("the responses")
			.extracting(response -> response.attribute("status"), response -> response.attribute("kind"),
					XmlElement::text)
			.containsExactly(tuple("200", "raw", ""), tuple("401", null, "denied"));
	}

	/**
	 * P is 97 times {@code v}. A name of 100 characters with a number gets its base cut, so that the ID has 100
	 * characters: {@code _2} leaves 98 characters of the base, and the lowest free number goes on when the cut base
	 * with the number is in use. {@code Paab} and {@code Paaa} have the same cut base {@code Pa}, so the second
	 * {@code Paab} gets {@code Pa_3}.
	 */
	@Test
	void convertGivesTheLowestFreeNumberWithTheBaseCutWhenLongNamesRepeat() {
		String[] names = { SHARED_START + "aaa", SHARED_START + "aaa", SHARED_START + "bbb", SHARED_START + "bbb",
				SHARED_START + "aab", SHARED_START + "aab" };
		StringBuilder operations = new StringBuilder();
		for (String name : names) {
			operations.append(compactOperation(name));
		}

		XmlElement invoker = convert(oldFile("", operations.toString()));

		assertThat(operations(invoker)).as("the IDs of the operations")
			.extracting(operation -> operation.attribute("id"))
			.containsExactly(SHARED_START + "aaa", SHARED_START + "a_2", SHARED_START + "bbb", SHARED_START + "b_2",
					SHARED_START + "aab", SHARED_START + "a_3");
	}

	/**
	 * {@value #LONG_NAMES} names of 100 characters share their first 97 characters, and each name has 2 operations.
	 * Each second operation needs a number, and from the number 10 the cut base of each of them is the same 97
	 * characters or less. So a search for a free ID that starts at {@code _2} again for each name walks past the
	 * numbers of all earlier names: about {@value #LONG_NAMES}²/2 tries. The number of names makes this search take
	 * far more than the bound of 5 s, and a search that goes on from the last number of its cut base takes far less, so
	 * the test tells the 2 apart on a slow machine and on a fast one: on the machine where the test was written, the
	 * conversion took about 45 s with the first search, and the whole test about 0.25 s with the second. With 15,000
	 * names, the first search took less than 5 s there. The operations have no child elements, the smallest form that
	 * the converter reads, so that the file of {@value #LONG_NAMES} × 2 operations has only about 12 MB. The bound
	 * excludes the read of the file.
	 */
	@Test
	void convertGivesEachOperationADifferentIdOfAtMost100CharactersWithinFiveSecondsWhenManyLongNamesRepeat() {
		StringBuilder operations = new StringBuilder();
		for (int i = 0; i < LONG_NAMES; i++) {
			String operation = compactOperation(SHARED_START + nameEnd(i));
			operations.append(operation).append(operation);
		}
		XmlElement oldRoot = InvokerCheckRun.treeOf(oldFile("", operations.toString()));

		Conversion conversion = assertTimeout(Duration.ofSeconds(5), () -> converter.convert(oldRoot, NO_LIMIT));

		List<String> ids = operations(conversion.invoker()).stream().map(operation -> operation.attribute("id")).toList();
		assertThat(ids).as("the IDs of the operations").hasSize(2 * LONG_NAMES).doesNotHaveDuplicates();
		assertThat(ids).as("the IDs of the operations").allMatch(id -> id.length() <= 100, "at most 100 characters");
	}

	/** @return the converted element tree of the old file, without a size limit */
	private XmlElement convert(String oldFile) {
		Conversion conversion = converter.convert(InvokerCheckRun.treeOf(oldFile), NO_LIMIT);
		assertThat(conversion.tooLarge()).as("the conversion is too large").isFalse();
		return conversion.invoker();
	}

	private static CheckResult check(String oldFile) {
		return CHECK.check(oldFile.getBytes(StandardCharsets.UTF_8));
	}

	private static SettingReader oneMegabyte() {
		SettingReader settings = mock(SettingReader.class);
		given(settings.integer(InvokerConfig.MAX_SIZE_MB)).willReturn(1);
		return settings;
	}

	/** @return the operations in the element {@code operations} of the converted invoker */
	private static List<XmlElement> operations(XmlElement invoker) {
		return invoker.child("operations").children("operation");
	}

	/** @return the 1 item of the converted config with the name */
	private static XmlElement item(XmlElement invoker, String name) {
		List<XmlElement> items = invoker.child("config")
			.children("item")
			.stream()
			.filter(item -> name.equals(item.attribute("name")))
			.toList();
		assertThat(items).as("the items with the name %s", name).hasSize(1);
		return items.getFirst();
	}

	/** @return the parameters of the request of a converted operation; empty when it has no element {@code params} */
	private static List<XmlElement> params(XmlElement operation) {
		XmlElement params = operation.child("request").child("params");
		return params == null ? List.of() : params.children("param");
	}

	/**
	 * @param items      the lines of the items after the public item {@code url} on the line 4
	 * @param operations the old operations
	 * @return an old file with the items and the operations; without items, the operation 1 starts on the line 7
	 */
	private static String oldFile(String items, String operations) {
		return "<invoker>\n"
				+ "  <name>Legacy VM Desk</name>\n"
				+ "  <requiredData>\n"
				+ URL_ITEM
				+ items
				+ "  </requiredData>\n"
				+ "  <operations>\n"
				+ operations
				+ "  </operations>\n"
				+ "</invoker>\n";
	}

	/** @return the line of an old private item with the text */
	private static String privateItem(String name, String text) {
		return "    <item name=\"" + name + "\" type=\"string\" visibility=\"private\">" + text + "</item>\n";
	}

	/** @return an old operation of 10 lines with the success status 200 and the fail status 401 */
	private static String oldOperation(String name, String method, String endpoint) {
		return oldOperation(name, method, endpoint, "<success status=\"200\"/>", "<fail status=\"401\"/>");
	}

	/**
	 * @param endpoint the text of the element {@code endpoint} as the file has it, on the line 4 of the operation
	 * @param success  the element {@code success}, on the line 7 of the operation
	 * @param fail     the element {@code fail}, on the line 8 of the operation
	 * @return an old operation of 10 lines with the attribute {@code type=""}
	 */
	private static String oldOperation(String name, String method, String endpoint, String success, String fail) {
		return "    <operation name=\"" + name + "\" type=\"\">\n"
				+ "      <request>\n"
				+ "        <method>" + method + "</method>\n"
				+ "        <endpoint>" + endpoint + "</endpoint>\n"
				+ "      </request>\n"
				+ "      <response>\n"
				+ "        " + success + "\n"
				+ "        " + fail + "\n"
				+ "      </response>\n"
				+ "    </operation>\n";
	}

	/** @return an old operation without child elements on 1 line, 121 bytes with a name of 100 characters */
	private static String compactOperation(String name) {
		return "<operation name=\"" + name + "\"/>\n";
	}

	/** @return 3 letters or digits that differ for each number from 0 to 238,327 */
	private static String nameEnd(int number) {
		int base = NAME_END_CHARACTERS.length();
		return "" + NAME_END_CHARACTERS.charAt(number / (base * base)) + NAME_END_CHARACTERS.charAt(number / base % base)
				+ NAME_END_CHARACTERS.charAt(number % base);
	}

}
