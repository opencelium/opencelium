package io.opencelium.core.invoker.legacy;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import io.opencelium.common.invoker.ConfigItem;
import io.opencelium.common.invoker.Invoker;
import io.opencelium.common.invoker.Operation;
import io.opencelium.core.invoker.check.InvokerCheckRun;
import io.opencelium.core.invoker.check.InvokerCheckService;
import io.opencelium.core.invoker.model.CheckResult;
import io.opencelium.core.invoker.model.InvokerConfig;
import io.opencelium.core.invoker.model.InvokerWarning;
import io.opencelium.core.settings.SettingReader;
import io.opencelium.core.testsupport.fixture.LegacyInvokerFiles;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.junit.jupiter.params.provider.Arguments.arguments;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;

/**
 * The converter makes the operations of an invoker of format version 1 from the operations of an old invoker file:
 * <ul>
 * <li>The old name gives the ID. Each character that an ID does not permit becomes {@code _}, an ID without an ASCII
 * letter at the start gets {@code op_} before it, an ID in use in {@code operations} or in {@code authentication} gets
 * {@code _2}, then {@code _3}, and a long ID is cut to 100 characters with the number. The name stays.</li>
 * <li>The first operation with {@code type="test"} is the test operation, and each other one gives the warning
 * {@code extra-test-operation}. The attribute {@code type} goes away, and so do the attributes {@code method} and
 * {@code protocol}. The old {@code method} gives the method of the request, and {@code success} and {@code fail} each
 * give 1 response with the status of the old element.</li>
 * <li>The old {@code endpoint} gives the URL. In the path part, a <code>{x}</code> that names no item becomes
 * {@code :x} and the path parameter {@code x}, and each character that a path parameter name does not permit becomes
 * {@code _} with the warning {@code path-parameter-renamed}. Each pair of the query string becomes a query parameter
 * with the decoded value as its default value, and a pair without {@code =} has no default value. A {@code :} in the
 * path part becomes <code>\:</code>, and each other <code>{</code> that does not start the placeholder of an item
 * becomes <code>\{</code>, also in a default value.</li>
 * <li><code>%{op.body.x}</code> in an item becomes <code>{#id.body.$.x}</code> with the ID of the operation
 * {@code op}, and <code>%{op.body}</code> becomes <code>{#id.body.$}</code>; the same applies to {@code header}. The
 * operation {@code op} becomes an authentication step. An item with more text than 1 step reference gets 1 step item
 * {@code <name>Step} for each step reference, with the next free number when the name is in use, and the old item
 * becomes a computed item that names them. Each step item counts against the size limit of the conversion.</li>
 * <li>When the test operation becomes an authentication step, the first operation that a connector test can execute
 * is the test operation, with the warning {@code test-operation-changed}; without such an operation the invoker has no
 * test operation, with the warning {@code test-operation-removed}.</li>
 * </ul>
 * The tests read each old file through the check, so that the result is the converted invoker as the check gives it,
 * after each rule that needs the check. A converted invoker is compared with the invoker model of its expected file of
 * format version 1. A rule of the operations places no item among the other items, so the order of the items does not
 * count in that comparison. A warning has the line number and the element path of its old part: the position of an old
 * operation counts among the operations of the old file, from 1.
 */
class OperationConversionTest {

	/** The check with the size limit of 1 MB, so that the converted invoker of each test file is below it. */
	private static final InvokerCheckService CHECK = InvokerCheckRun.checkService(oneMegabyte());

	/** A size limit of the XML form that no conversion of a test file passes. */
	private static final long NO_LIMIT = Long.MAX_VALUE;

	/** The public item {@code url}, on the line 4 of each old file; the endpoints start with its placeholder. */
	private static final String URL_ITEM = "    <item name=\"url\" type=\"string\" visibility=\"public\"/>\n";

	private static final String URL_ITEM_CONVERTED = "    <item name=\"url\" access=\"public\"/>\n";

	/** An old operation that a private item names, so that it becomes an authentication step. */
	private static final String LOGIN = oldOperation("name=\"login\" type=\"\"", "POST", "{url}/api/session");

	/** The authentication step that {@link #LOGIN} gives. */
	private static final String LOGIN_STEP = operation("login", "login", "POST", "{url}/api/session", "");

	/** An old operation without a parameter, so that a connector test can execute it. */
	private static final String GET_VM = oldOperation("name=\"GetVM\" type=\"\"", "GET", "{url}/api/vcenter/vm");

	/** The operation that {@link #GET_VM} gives. */
	private static final String GET_VM_CONVERTED = operation("GetVM", "GetVM", "GET", "{url}/api/vcenter/vm", "");

	/** An old operation with the path parameter {@code VM}, so that a connector test cannot execute it. */
	private static final String GET_VM_DETAILS = oldOperation("name=\"GetVMDetails\" type=\"\"", "GET",
			"{url}/api/vcenter/vm/{VM}");

	private static final String OPERATION_1 = "/invoker/operations/operation[1]";

	private static final String OPERATION_2 = "/invoker/operations/operation[2]";

	private static final String OPERATION_3 = "/invoker/operations/operation[3]";

	/** The number of step references in the 1 private item of the file above the size limit. */
	private static final int STEP_REFERENCES = 400;

	/**
	 * The size limit that the step items of {@value #STEP_REFERENCES} step references pass: the text
	 * <code>{#login.body.$.token}</code> of a step item alone has 21 bytes, so the texts of the step items add 8,400
	 * bytes to the XML form, and their names and placeholders add more.
	 */
	private static final long STEP_ITEMS_LIMIT = 4_000;

	/** The number of parameters that the endpoint of the 1 operation of the file above the size limit gives. */
	private static final int PARAMETERS = 2_000;

	/**
	 * The size limit that the parameter elements of {@value #PARAMETERS} query pairs or path placeholders pass: each
	 * parameter name has 9 characters, so the names alone have 18,000 bytes, and each parameter element adds at least
	 * <code>&lt;param name="" in="path"/&gt;</code>, 26 bytes, around its name.
	 */
	private static final long PARAMETERS_LIMIT = 2_000;

	private final LegacyInvokerConverter converter = new LegacyInvokerConverter();

	@ParameterizedTest(name = "{0}")
	@MethodSource("operationRules")
	void checkGivesTheConvertedOperationsWhenTheOldFileHasOperationsWithARule(String rule, String oldFile,
			String convertedFile) {
		assertConvertedTo(oldFile, convertedFile);
	}

	static Stream<Arguments> operationRules() {
		return Stream.of(
				arguments("an operation with a method, an endpoint, success and fail",
						oldFile("", oldOperation("name=\"CreateVM\" type=\"\"", "POST", "{url}/api/vcenter/vm",
								"201", "400")),
						convertedFile("", "", null,
								operation("CreateVM", "CreateVM", "POST", "{url}/api/vcenter/vm", "", "201", "400"))),
				arguments("a name with characters that an ID does not permit",
						oldFile("", oldOperation("name=\"Get VM.list\" type=\"\"", "GET", "{url}/api/vcenter/vm")),
						convertedFile("", "", null,
								operation("Get_VM_list", "Get VM.list", "GET", "{url}/api/vcenter/vm", ""))),
				arguments("names without an ASCII letter at the start",
						oldFile("", oldOperation("name=\"1stCall\" type=\"\"", "GET", "{url}/api/first")
								+ oldOperation("name=\"_private\" type=\"\"", "GET", "{url}/api/private")
								+ oldOperation("name=\"Über\" type=\"\"", "GET", "{url}/api/over")),
						convertedFile("", "", null, operation("op_1stCall", "1stCall", "GET", "{url}/api/first", "")
								+ operation("op__private", "_private", "GET", "{url}/api/private", "")
								+ operation("op__ber", "Über", "GET", "{url}/api/over", ""))),
				arguments("3 names that give the same ID",
						oldFile("", oldOperation("name=\"List VMs\" type=\"\"", "GET", "{url}/api/vcenter/vm")
								+ oldOperation("name=\"List.VMs\" type=\"\"", "GET", "{url}/api/vcenter/vm")
								+ oldOperation("name=\"List/VMs\" type=\"\"", "GET", "{url}/api/vcenter/vm")),
						convertedFile("", "", null,
								operation("List_VMs", "List VMs", "GET", "{url}/api/vcenter/vm", "")
										+ operation("List_VMs_2", "List.VMs", "GET", "{url}/api/vcenter/vm", "")
										+ operation("List_VMs_3", "List/VMs", "GET", "{url}/api/vcenter/vm", ""))),
				arguments("2 long names that give the same ID of 100 characters",
						oldFile("", oldOperation("name=\"" + "v".repeat(120) + "\" type=\"\"", "GET", "{url}/api/a")
								+ oldOperation("name=\"" + "v".repeat(100) + "w\" type=\"\"", "GET", "{url}/api/b")),
						convertedFile("", "", null,
								operation("v".repeat(100), "v".repeat(120), "GET", "{url}/api/a", "")
										+ operation("v".repeat(98) + "_2", "v".repeat(100) + "w", "GET", "{url}/api/b",
												""))),
				arguments("the first operation with type test",
						oldFile("", oldOperation("name=\"GetHosts\" type=\"\"", "GET", "{url}/api/vcenter/host")
								+ oldOperation("name=\"GetVM\" type=\"test\"", "GET", "{url}/api/vcenter/vm")),
						convertedFile("", "", "GetVM",
								operation("GetHosts", "GetHosts", "GET", "{url}/api/vcenter/host", "")
										+ GET_VM_CONVERTED)),
				arguments("the type page, another type, method and protocol",
						oldFile("", oldOperation("name=\"GetVM\" type=\"page\" method=\"GET\" protocol=\"https\"", "GET",
								"{url}/api/vcenter/vm")
								+ oldOperation("name=\"GetHosts\" type=\"list\"", "GET", "{url}/api/vcenter/host")),
						convertedFile("", "", null, GET_VM_CONVERTED
								+ operation("GetHosts", "GetHosts", "GET", "{url}/api/vcenter/host", ""))));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("urlRules")
	void checkGivesTheConvertedUrlWhenTheOldEndpointHasAPartWithARule(String rule, String items, String endpoint,
			String convertedItems, String url, String params) {
		assertConvertedTo(oldFile(items, oldOperation("name=\"GetVM\" type=\"\"", "GET", endpoint)),
				convertedFile(convertedItems, "", null, operation("GetVM", "GetVM", "GET", url, params)));
	}

	static Stream<Arguments> urlRules() {
		return Stream.of(
				arguments("{x} in the path that names no item", "",
						"{url}/api/vcenter/vm/{VM}/hardware/disk/{DISK}", "",
						"{url}/api/vcenter/vm/:VM/hardware/disk/:DISK", pathParam("VM") + pathParam("DISK")),
				arguments("{x} in the path that names an item",
						"    <item name=\"version\" type=\"string\" visibility=\"public\">v1</item>\n",
						"{url}/api/{version}/vm",
						"    <item name=\"version\" access=\"public\">v1</item>\n", "{url}/api/{version}/vm", ""),
				arguments("a path parameter name with a character that it does not permit", "",
						"{url}/api/vcenter/vm/{VM-ID}", "", "{url}/api/vcenter/vm/:VM_ID", pathParam("VM_ID")),
				arguments("a colon, a path parameter and a query pair", "",
						"{url}/tagging/tag/id:{REPLACE-WITH-TAG-URN}?api-version=2022-08-01", "",
						"{url}/tagging/tag/id\\::REPLACE_WITH_TAG_URN",
						pathParam("REPLACE_WITH_TAG_URN") + queryParam("api-version", "2022-08-01")),
				arguments("a colon in the path", "", "{url}/v1/items:search", "", "{url}/v1/items\\:search", ""),
				arguments("query pairs with an encoded value and without =", "",
						"{url}/api/vcenter/vm?filter.names=web%20server&amp;verbose&amp;limit=10", "",
						"{url}/api/vcenter/vm", queryParam("filter.names", "web server")
								+ "<param name=\"verbose\" in=\"query\"/>" + queryParam("limit", "10")),
				arguments("braces that start no placeholder of an item, before the path and in a query value",
						"    <item name=\"apiKey\" type=\"string\" visibility=\"protected\"/>\n",
						"https://{region}.example.com:8443/api/vm?name={vmName}&amp;key={apiKey}",
						"    <item name=\"apiKey\" access=\"protected\"/>\n", "https://\\{region}.example.com:8443/api/vm",
						queryParam("name", "\\{vmName}") + queryParam("key", "{apiKey}")));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("stepReferences")
	void checkGivesTheStepReferenceAndTheAuthenticationStepWhenAnOldItemNamesTheResponseOfAnOperation(String rule,
			String oldFile, String convertedFile) {
		assertConvertedTo(oldFile, convertedFile);
	}

	static Stream<Arguments> stepReferences() {
		return Stream.of(
				arguments("%{op.body.x}", oldFile(privateItem("session", "%{login.body.access_token}"), LOGIN + GET_VM),
						convertedFile(convertedPrivateItem("session", "{#login.body.$.access_token}"), LOGIN_STEP, null,
								GET_VM_CONVERTED)),
				arguments("%{op.body}", oldFile(privateItem("session", "%{login.body}"), LOGIN + GET_VM),
						convertedFile(convertedPrivateItem("session", "{#login.body.$}"), LOGIN_STEP, null, GET_VM_CONVERTED)),
				arguments("%{op.body.x} with a nested path",
						oldFile(privateItem("session", "%{login.body.data.token}"), LOGIN + GET_VM),
						convertedFile(convertedPrivateItem("session", "{#login.body.$.data.token}"), LOGIN_STEP, null,
								GET_VM_CONVERTED)),
				arguments("%{op.header.x}",
						oldFile(privateItem("session", "%{login.header.Authorization}"), LOGIN + GET_VM),
						convertedFile(convertedPrivateItem("session", "{#login.header.$.Authorization}"), LOGIN_STEP, null,
								GET_VM_CONVERTED)),
				arguments("%{op.header}", oldFile(privateItem("session", "%{login.header}"), LOGIN + GET_VM),
						convertedFile(convertedPrivateItem("session", "{#login.header.$}"), LOGIN_STEP, null, GET_VM_CONVERTED)),
				arguments("2 items that name 1 operation",
						oldFile(privateItem("session", "%{login.body.access_token}")
								+ privateItem("refresh", "%{login.body.refresh_token}"), LOGIN + GET_VM),
						convertedFile(convertedPrivateItem("session", "{#login.body.$.access_token}")
								+ convertedPrivateItem("refresh", "{#login.body.$.refresh_token}"), LOGIN_STEP, null,
								GET_VM_CONVERTED)),
				arguments("an operation whose name is no ID",
						oldFile(privateItem("session", "%{1login.body.token}"),
								oldOperation("name=\"1login\" type=\"\"", "POST", "{url}/api/session") + GET_VM),
						convertedFile(convertedPrivateItem("session", "{#op_1login.body.$.token}"),
								operation("op_1login", "1login", "POST", "{url}/api/session", ""), null,
								GET_VM_CONVERTED)));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("stepItems")
	void checkGivesAStepItemForEachStepReferenceWhenAnOldItemHasMoreTextThanOneStepReference(String rule,
			String oldFile, String convertedFile) {
		assertConvertedTo(oldFile, convertedFile);
	}

	static Stream<Arguments> stepItems() {
		return Stream.of(
				arguments("text before the step reference",
						oldFile(privateItem("auth", "Bearer %{login.body.token}"), LOGIN + GET_VM),
						convertedFile(convertedPrivateItem("authStep", "{#login.body.$.token}")
								+ convertedPrivateItem("auth", "Bearer {authStep}"), LOGIN_STEP, null, GET_VM_CONVERTED)),
				arguments("2 step references",
						oldFile(privateItem("auth", "%{login.body.token_type} %{login.body.access_token}"),
								LOGIN + GET_VM),
						convertedFile(convertedPrivateItem("authStep", "{#login.body.$.token_type}")
								+ convertedPrivateItem("authStep_2", "{#login.body.$.access_token}")
								+ convertedPrivateItem("auth", "{authStep} {authStep_2}"), LOGIN_STEP, null, GET_VM_CONVERTED)),
				arguments("the name authStep in use",
						oldFile(privateItem("auth", "Bearer %{login.body.token}")
								+ "    <item name=\"authStep\" type=\"string\" visibility=\"public\"/>\n", LOGIN + GET_VM),
						convertedFile(convertedPrivateItem("authStep_2", "{#login.body.$.token}")
								+ convertedPrivateItem("auth", "Bearer {authStep_2}")
								+ "    <item name=\"authStep\" access=\"public\"/>\n", LOGIN_STEP, null,
								GET_VM_CONVERTED)),
				arguments("the names authStep and authStep_2 in use",
						oldFile("    <item name=\"authStep\" type=\"string\" visibility=\"public\"/>\n"
								+ privateItem("auth", "Bearer %{login.body.token}")
								+ "    <item name=\"authStep_2\" type=\"string\" visibility=\"public\"/>\n",
								LOGIN + GET_VM),
						convertedFile("    <item name=\"authStep\" access=\"public\"/>\n"
								+ convertedPrivateItem("authStep_3", "{#login.body.$.token}")
								+ convertedPrivateItem("auth", "Bearer {authStep_3}")
								+ "    <item name=\"authStep_2\" access=\"public\"/>\n", LOGIN_STEP, null,
								GET_VM_CONVERTED)));
	}

	/**
	 * The old operation {@code op_1x} gives the ID {@code op_1x}, and the old operation {@code 1x} gives the same ID
	 * with {@code op_} before it. {@code 1x} becomes an authentication step, so the 2 IDs are in different lists, and
	 * still they differ: 1 of them gets {@code _2}. The step reference names the ID of the step.
	 */
	@Test
	void checkGivesTheStepAndTheOperationDifferentIdsWhenTheirOldNamesGiveTheSameId() {
		CheckResult result = check(oldFile(privateItem("token", "%{1x.body.token}"),
				oldOperation("name=\"op_1x\" type=\"\"", "GET", "{url}/api/vcenter/vm")
						+ oldOperation("name=\"1x\" type=\"\"", "POST", "{url}/api/session")));

		assertThat(result.errors()).as("the errors of the converted invoker").isEmpty();
		Invoker invoker = result.invoker();
		assertThat(invoker.authentication()).as("the names of the authentication steps")
			.extracting(Operation::name)
			.containsExactly("1x");
		assertThat(invoker.operations()).as("the names of the operations").extracting(Operation::name)
			.containsExactly("op_1x");
		String stepId = invoker.authentication().getFirst().id();
		assertThat(List.of(stepId, invoker.operations().getFirst().id())).as("the IDs of the step and the operation")
			.containsExactlyInAnyOrder("op_1x", "op_1x_2");
		assertThat(invoker.config()).as("the items")
			.filteredOn(item -> item.name().equals("token"))
			.singleElement()
			.extracting(ConfigItem::value)
			.isEqualTo("{#" + stepId + ".body.$.token}");
	}

	/**
	 * The old test operation {@code login} on the line of the operation 1 becomes an authentication step. A connector
	 * test cannot execute an operation with a path parameter without a default value, and it can execute an operation
	 * with a query parameter without a default value, which is not required.
	 */
	@ParameterizedTest(name = "{0}")
	@MethodSource("changedTestOperations")
	void checkGivesTheFirstExecutableOperationWithTestOperationChangedWhenTheOldTestOperationBecomesAStep(
			String rule, String oldFile, int loginLine, String testOperation) {
		CheckResult result = check(oldFile);

		assertThat(result.errors()).as("the errors of the converted invoker").isEmpty();
		assertThat(result.invoker().authentication()).as("the authentication steps")
			.extracting(Operation::id)
			.containsExactly("login");
		assertThat(result.invoker().test()).as("the test operation").isEqualTo(testOperation);
		assertThat(result.warnings()).as("the conversion warnings")
			.extracting(InvokerWarning::line, InvokerWarning::path, warning -> warning.code().code())
			.containsExactly(tuple(loginLine, OPERATION_1, "test-operation-changed"));
	}

	static Stream<Arguments> changedTestOperations() {
		String login = oldOperation("name=\"login\" type=\"test\"", "POST", "{url}/api/session");
		String token = privateItem("token", "%{login.body.token}");
		return Stream.of(
				arguments("the operation after the step", LegacyInvokerFiles.withLoginStep("web"),
						LegacyInvokerFiles.LOGIN_LINE, "GetVM"),
				arguments("an operation with a path parameter before it",
						oldFile(token, login + GET_VM_DETAILS + GET_VM), operationLine(1, 1), "GetVM"),
				arguments("an operation with a query parameter without a default value",
						oldFile(token, login + GET_VM_DETAILS + oldOperation("name=\"SearchVMs\" type=\"\"", "GET",
								"{url}/api/vcenter/vm?names")),
						operationLine(1, 1), "SearchVMs"));
	}

	@Test
	void checkGivesNoTestOperationWithTestOperationRemovedWhenTheOldTestOperationBecomesAStepAndNoneIsExecutable() {
		CheckResult result = check(oldFile(privateItem("token", "%{login.body.token}"),
				oldOperation("name=\"login\" type=\"test\"", "POST", "{url}/api/session") + GET_VM_DETAILS
						+ oldOperation("name=\"GetVMDisk\" type=\"\"", "GET",
								"{url}/api/vcenter/vm/{VM}/hardware/disk/{DISK}")));

		assertThat(result.errors()).as("the errors of the converted invoker").isEmpty();
		assertThat(result.invoker().authentication()).as("the authentication steps")
			.extracting(Operation::id)
			.containsExactly("login");
		assertThat(result.invoker().operations()).as("the operations")
			.extracting(Operation::id)
			.containsExactly("GetVMDetails", "GetVMDisk");
		assertThat(result.invoker().test()).as("the test operation").isNull();
		assertThat(result.warnings()).as("the conversion warnings")
			.extracting(InvokerWarning::line, InvokerWarning::path, warning -> warning.code().code())
			.containsExactly(tuple(operationLine(1, 1), OPERATION_1, "test-operation-removed"));
	}

	@Test
	void checkGivesExtraTestOperationForEachLaterOperationWithTypeTestWhenTheOldFileHasMoreThanOneTestOperation() {
		CheckResult result = check(oldFile("",
				oldOperation("name=\"GetVM\" type=\"test\"", "GET", "{url}/api/vcenter/vm")
						+ oldOperation("name=\"GetHosts\" type=\"test\"", "GET", "{url}/api/vcenter/host")
						+ oldOperation("name=\"GetClusters\" type=\"test\"", "GET", "{url}/api/vcenter/cluster")));

		assertThat(result.errors()).as("the errors of the converted invoker").isEmpty();
		assertThat(result.invoker().test()).as("the test operation").isEqualTo("GetVM");
		assertThat(result.invoker().operations()).as("the operations")
			.extracting(Operation::id)
			.containsExactly("GetVM", "GetHosts", "GetClusters");
		assertThat(result.warnings()).as("the conversion warnings")
			.extracting(InvokerWarning::line, InvokerWarning::path, warning -> warning.code().code())
			.containsExactly(tuple(operationLine(0, 2), OPERATION_2, "extra-test-operation"),
					tuple(operationLine(0, 3), OPERATION_3, "extra-test-operation"));
	}

	@Test
	void checkGivesPathParameterRenamedAtTheOldEndpointWhenAPathParameterNameHasACharacterThatItDoesNotPermit() {
		CheckResult result = check(oldFile("", GET_VM
				+ oldOperation("name=\"GetVMDetails\" type=\"\"", "GET", "{url}/api/vcenter/vm/{VM-ID}")));

		assertThat(result.errors()).as("the errors of the converted invoker").isEmpty();
		assertThat(result.warnings()).as("the conversion warnings")
			.extracting(InvokerWarning::line, InvokerWarning::path, warning -> warning.code().code())
			.containsExactly(
					tuple(endpointLine(0, 2), OPERATION_2 + "/request/endpoint", "path-parameter-renamed"));
	}

	/**
	 * The test operation {@code login} of the operation 1 becomes an authentication step, so the warning
	 * {@code test-operation-changed} needs the check of the converted invoker, and it is about a part that comes before
	 * the endpoint of the operation 2 with the warning {@code path-parameter-renamed}. That operation has a path
	 * parameter, so the operation 3 is the test operation.
	 */
	@Test
	void checkGivesTheWarningsInTheOrderOfTheFileWhenTheTestOperationChangesBeforeAPathParameterIsRenamed() {
		CheckResult result = check(oldFile(privateItem("token", "%{login.body.token}"),
				oldOperation("name=\"login\" type=\"test\"", "POST", "{url}/api/session")
						+ oldOperation("name=\"GetVMDetails\" type=\"\"", "GET", "{url}/api/vcenter/vm/{VM-ID}")
						+ GET_VM));

		assertThat(result.errors()).as("the errors of the converted invoker").isEmpty();
		assertThat(result.invoker().test()).as("the test operation").isEqualTo("GetVM");
		assertThat(result.warnings()).as("the conversion warnings")
			.extracting(InvokerWarning::line, InvokerWarning::path, warning -> warning.code().code())
			.containsExactly(tuple(operationLine(1, 1), OPERATION_1, "test-operation-changed"),
					tuple(endpointLine(1, 2), OPERATION_2 + "/request/endpoint", "path-parameter-renamed"));
	}

	/**
	 * The file has each part of an operation whose rule names no warning: names that are no ID, the type test of the
	 * first test operation, the types page and list, the attributes method and protocol, a path parameter with a
	 * correct name, query pairs, a colon in the path, an authentication step and an item with more text than 1 step
	 * reference.
	 */
	@Test
	void checkGivesNoWarningWhenNoOldOperationHasAPartWithAWarningRule() {
		CheckResult result = check(oldFile(privateItem("auth", "Bearer %{login.body.token}"),
				oldOperation("name=\"login\" type=\"\" method=\"POST\"", "POST", "{url}/api/session")
						+ oldOperation("name=\"Get VM.list\" type=\"test\"", "GET",
								"{url}/api/vcenter/vm?filter.names=web%20server&amp;verbose")
						+ oldOperation("name=\"GetVMDetails\" type=\"page\" protocol=\"https\"", "GET",
								"{url}/api/vcenter/vm/{VM}")
						+ oldOperation("name=\"SearchItems\" type=\"list\"", "POST", "{url}/v1/items:search")));

		assertThat(result.errors()).as("the errors of the converted invoker").isEmpty();
		assertThat(result.converted()).as("the file is converted").isTrue();
		assertThat(result.warnings()).as("the conversion warnings").isEmpty();
	}

	/**
	 * Each of the {@value #STEP_REFERENCES} step references of 1 private item gives a step item, so the conversion adds
	 * more bytes to the XML form than the limit of {@value #STEP_ITEMS_LIMIT} bytes, and the conversion is too large.
	 * Without a limit, the same file gives the item {@code url}, the step items and the old item.
	 */
	@Test
	void convertGivesATooLargeConversionWhenTheStepItemsThatItAddsPassTheLimit() {
		String oldFile = oldFile(privateItem("session", "%{login.body.token}".repeat(STEP_REFERENCES)), LOGIN + GET_VM);

		Conversion limited = converter.convert(InvokerCheckRun.treeOf(oldFile), STEP_ITEMS_LIMIT);
		Conversion unlimited = converter.convert(InvokerCheckRun.treeOf(oldFile), NO_LIMIT);

		assertThat(limited.tooLarge()).as("the conversion with the limit is too large").isTrue();
		assertThat(unlimited.tooLarge()).as("the conversion without a limit is too large").isFalse();
		assertThat(unlimited.invoker().child("config").children("item")).as("the items of the config")
			.hasSize(1 + STEP_REFERENCES + 1);
	}

	/**
	 * The URL rules add 1 parameter element for each query pair and for each placeholder of the path that names no item,
	 * so the {@value #PARAMETERS} parameters of 1 endpoint add more bytes to the XML form than the limit of
	 * {@value #PARAMETERS_LIMIT} bytes, and the conversion is too large. Without a limit, the same file gives the request
	 * with each parameter.
	 */
	@ParameterizedTest(name = "{0}")
	@MethodSource("manyParameters")
	void convertGivesATooLargeConversionWhenTheParametersThatItAddsPassTheLimit(String rule, String endpoint) {
		String oldFile = oldFile("", oldOperation("name=\"GetVM\" type=\"\"", "GET", endpoint));

		Conversion limited = converter.convert(InvokerCheckRun.treeOf(oldFile), PARAMETERS_LIMIT);
		Conversion unlimited = converter.convert(InvokerCheckRun.treeOf(oldFile), NO_LIMIT);

		assertThat(limited.tooLarge()).as("the conversion with the limit is too large").isTrue();
		assertThat(unlimited.tooLarge()).as("the conversion without a limit is too large").isFalse();
		assertThat(unlimited.invoker().child("operations").child("operation").child("request").child("params")
			.children("param")).as("the parameters of the request").hasSize(PARAMETERS);
	}

	static Stream<Arguments> manyParameters() {
		return Stream.of(arguments("query pairs without =", "{url}/api/vcenter/vm?" + texts("query%04d", "&amp;")),
				arguments("placeholders of the path that name no item",
						"{url}/api/vcenter/" + texts("{param%04d}", "/")));
	}

	/**
	 * Compares the converted invoker with the invoker model of the expected file. The expected file is read first, so
	 * that an error in it does not look like an error of the converter.
	 */
	private static void assertConvertedTo(String oldFile, String convertedFile) {
		Invoker expected = InvokerCheckRun.modelOf(convertedFile);

		CheckResult result = check(oldFile);

		assertThat(result.errors()).as("the errors of the converted invoker").isEmpty();
		assertThat(result.converted()).as("the file is converted").isTrue();
		assertThat(result.invoker()).as("the converted invoker")
			.usingRecursiveComparison()
			.ignoringCollectionOrderInFields("config")
			.isEqualTo(expected);
	}

	/**
	 * @param format    the format of 1 text with the number of the text
	 * @param separator the text between 2 texts
	 * @return {@value #PARAMETERS} texts with the numbers from 0, each with 9 characters outside the braces
	 */
	private static String texts(String format, String separator) {
		return IntStream.range(0, PARAMETERS)
			.mapToObj(number -> format.formatted(number))
			.collect(Collectors.joining(separator));
	}

	private static CheckResult check(String oldFile) {
		return CHECK.check(oldFile.getBytes(StandardCharsets.UTF_8));
	}

	private static SettingReader oneMegabyte() {
		SettingReader settings = mock(SettingReader.class);
		given(settings.integer(InvokerConfig.MAX_SIZE_MB)).willReturn(1);
		return settings;
	}

	/**
	 * @param items      the lines of the items after the public item {@code url} on the line 4
	 * @param operations the old operations, each of 10 lines
	 * @return an old file with the name {@code Legacy VM Desk}, the items and the operations; the operation 1 starts on
	 *         the line 7 plus the number of lines of the items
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

	/**
	 * @param itemLines the number of lines of the items after the item {@code url} in {@link #oldFile}
	 * @param position  the position of the old operation, from 1
	 * @return the line of the start tag of the old operation
	 */
	private static int operationLine(int itemLines, int position) {
		return 7 + itemLines + 10 * (position - 1);
	}

	/** @return the line of the endpoint of the old operation, the line 4 of the operation */
	private static int endpointLine(int itemLines, int position) {
		return operationLine(itemLines, position) + 3;
	}

	/** @return an old operation of 10 lines with the success status 200 and the fail status 401 */
	private static String oldOperation(String attributes, String method, String endpoint) {
		return oldOperation(attributes, method, endpoint, "200", "401");
	}

	/**
	 * @param attributes the attributes of the start tag, for example <code>name="GetVM" type=""</code>
	 * @param endpoint   the text of the element {@code endpoint} as the file has it, on the line 4 of the operation
	 * @return an old operation of 10 lines: a request with only a method and an endpoint, and a response with a
	 *         {@code success} and a {@code fail} without child elements
	 */
	private static String oldOperation(String attributes, String method, String endpoint, String success,
			String fail) {
		return "    <operation " + attributes + ">\n"
				+ "      <request>\n"
				+ "        <method>" + method + "</method>\n"
				+ "        <endpoint>" + endpoint + "</endpoint>\n"
				+ "      </request>\n"
				+ "      <response>\n"
				+ "        <success status=\"" + success + "\"/>\n"
				+ "        <fail status=\"" + fail + "\"/>\n"
				+ "      </response>\n"
				+ "    </operation>\n";
	}

	/** @return the line of an old private item with the text */
	private static String privateItem(String name, String text) {
		return "    <item name=\"" + name + "\" type=\"string\" visibility=\"private\">" + text + "</item>\n";
	}

	/**
	 * @param items      the lines of the items after the item {@code url}
	 * @param steps      the authentication steps; empty for a file without the element {@code authentication}
	 * @param test       the ID of the test operation; {@code null} for a file without the attribute {@code test}
	 * @param operations the operations
	 * @return a file of format version 1 with the name {@code Legacy VM Desk}
	 */
	private static String convertedFile(String items, String steps, String test, String operations) {
		return "<invoker formatVersion=\"1\">\n"
				+ "  <name>Legacy VM Desk</name>\n"
				+ "  <config>\n"
				+ URL_ITEM_CONVERTED
				+ items
				+ "  </config>\n"
				+ (steps.isEmpty() ? "" : "  <authentication>\n" + steps + "  </authentication>\n")
				+ "  <operations" + (test == null ? "" : " test=\"" + test + "\"") + ">\n"
				+ operations
				+ "  </operations>\n"
				+ "</invoker>\n";
	}

	/** @return an operation of format version 1 with the responses 200 and 401 */
	private static String operation(String id, String name, String method, String url, String params) {
		return operation(id, name, method, url, params, "200", "401");
	}

	/**
	 * @param params the parameters of the request; empty for a request without the element {@code params}
	 * @return an operation of format version 1 with 2 responses without a body
	 */
	private static String operation(String id, String name, String method, String url, String params,
			String success, String fail) {
		return "    <operation id=\"" + id + "\" name=\"" + name + "\">\n"
				+ "      <request method=\"" + method + "\" url=\"" + url + "\">"
				+ (params.isEmpty() ? "" : "<params>" + params + "</params>") + "</request>\n"
				+ "      <responses><response status=\"" + success + "\"/><response status=\"" + fail
				+ "\"/></responses>\n"
				+ "    </operation>\n";
	}

	private static String pathParam(String name) {
		return "<param name=\"" + name + "\" in=\"path\"/>";
	}

	private static String queryParam(String name, String value) {
		return "<param name=\"" + name + "\" in=\"query\">" + value + "</param>";
	}

	/** @return the line of a private item of format version 1 with the text */
	private static String convertedPrivateItem(String name, String text) {
		return "    <item name=\"" + name + "\" access=\"private\">" + text + "</item>\n";
	}

}
