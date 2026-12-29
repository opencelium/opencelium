package io.opencelium.core.workflow.rules;

import java.lang.management.ManagementFactory;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import com.sun.management.ThreadMXBean;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.core.testsupport.fixture.WorkflowFixture;
import io.opencelium.core.variables.facts.VariableFacts;
import io.opencelium.core.workflow.shared.WorkflowBody;
import io.opencelium.execution.reference.ReferencePath;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The places of a secret global variable, with given facts of each name. An error and a warning have the alias of the
 * node and the JSON Pointer of the text with the reference.
 * <ul>
 * <li>A header of a raw request can hold a secret global variable when the address of the node is an address of that
 * global variable. Another address, and a URL without an address, give {@code secret-address-refused}: an error at a new
 * node and at a changed node, and a warning at a node without a change.</li>
 * <li>A script gets no secret, so an input of a script never holds a secret global variable, also when the script is the
 * value of such a header. It gives {@code secret-not-in-header} in the same cases. The code of a script names no global
 * variable.</li>
 * <li>A URL that is a script has no address before a run, so a header of that node gives
 * {@code secret-address-refused}.</li>
 * <li>No reference reads the headers of the request of a node with a secret global variable, also not a header without
 * the secret. The text with that reference gets the error {@code secret-read-by-reference}, also in a node without a
 * change.</li>
 * <li>Without {@code execute}, an OpenCelium user can learn that a name is secret only from a node without a change: a
 * new or changed node with that name gets only {@code global-variable-not-usable}, and a reader of its headers gets no
 * error.</li>
 * <li>A header {@code Authorization}, {@code Proxy-Authorization} or {@code Cookie} with a global variable that is not
 * secret gives the warning {@code credential-not-secret}. A header name is not case-sensitive.</li>
 * </ul>
 * {@link GlobalVariableRulesTest} has each place of a node that never holds a secret global variable.
 */
class SecretPlaceRulesTest {

	private static final String NOT_USABLE = "global-variable-not-usable";

	private static final String ADDRESS_REFUSED = "secret-address-refused";

	private static final String NOT_IN_HEADER = "secret-not-in-header";

	private static final String READ_BY_REFERENCE = "secret-read-by-reference";

	private static final String CREDENTIAL_NOT_SECRET = "credential-not-secret";

	/** The text in a node of {@link #placesOfAReference()} that a test replaces by a reference. */
	private static final String TEXT = "TEXT";

	/** The headers of a raw request with the secret global variable {@code chatToken}. */
	private static final String CHAT_HEADER = "{ \"Authorization\": \"Bearer {#global.chatToken}\","
			+ " \"X-Team\": \"Support\" }";

	/** A raw request that holds {@code chatToken} and goes to an address of that global variable. */
	private static final String SEND_MESSAGE = request("https://chat.example.com/messages", CHAT_HEADER);

	private static final Found READER_ERROR = new Found("report_1", "/draft/nodes/report_1/request/body",
			READ_BY_REFERENCE);

	/** Each other name is a global variable that is not secret and that the OpenCelium user can use. */
	private final Map<String, VariableFacts> variables = new HashMap<>(
			Map.of("chatToken", secretFor("https://chat.example.com:443", "http://localhost:8080")));

	/** Gives only addresses of the question, as the global variables do. */
	private final BiFunction<Map<String, Set<ReferencePath>>, Set<String>, Map<String, VariableFacts>> facts = (pathsByName,
			addresses) -> pathsByName.keySet().stream().collect(Collectors.toMap(Function.identity(), name -> {
				VariableFacts known = variables.getOrDefault(name, new VariableFacts(true, true, false, Set.of()));
				return new VariableFacts(known.usable(), known.insideLimit(), known.secret(),
						known.addresses().stream().filter(addresses::contains).collect(Collectors.toSet()),
						known.pathsWithoutValue());
			}));

	/** The second column has the path parameters of the request. */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', textBlock = """
			https://chat.example.com/messages                         | {}
			HTTPS://Chat.Example.com:443/messages                     | {}
			http://localhost:8080/messages                            | {}
			https://chat.example.com/{#global.team}?at={#global.time} | {}
			https://chat.example.com/channels/:channel                | { "channel": "support" }
			""")
	void examineGivesNoErrorAndNoWarningWhenEachHeaderOfARequestNamesASecretForTheAddressOfTheNode(String url,
			String path) {
		CheckResult result = examineNew(WorkflowFixture.withNode("sendMessage_1", """
				{ "type": "request", "method": "POST", "url": "URL", "request": { "path": PATH, "header": {
				  "Authorization": "Bearer {#global.chatToken}", "X-Api-Key": "{#global.chatToken}",
				  "X-Keys": [ "first", "{#global.chatToken}" ],
				  "X-Text": { "$oc_expr": "{#global.chatToken} orElse 'none'" } } } }
				""".replace("URL", url).replace("PATH", path)));

		assertThat(found(result.errors())).as("the errors").isEmpty();
		assertThat(found(result.warnings())).as("the warnings").isEmpty();
	}

	/** The workflow also has a node with a correct address, so the test shows that only the address decides. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "https://api.example.com/messages", "http://chat.example.com/messages",
			"https://chat.example.com:8443/messages", "https://chat.example.com.evil.example/messages",
			"https://{#global.user}@evil.example/messages", "https://evil.example/chat.example.com",
			"{#global.chatUrl}/messages", "https://{#global.host}/messages",
			"https://chat.example.com{#global.domain}/messages", "https://chat.example.com:{#global.port}/messages",
			"https://:host/messages", "https://chat.example.com:port/messages" })
	void examineGivesAnErrorOnlyAtTheHeaderOfTheNodeWithAnotherAddressWhen2NodesNameTheSecret(String url) {
		CheckResult result = examineNew(
				workflow(Map.of("sendMessage_1", SEND_MESSAGE, "other_1", request(url, CHAT_HEADER))));

		assertThat(found(result.errors())).as("the errors").containsExactly(
				new Found("other_1", "/draft/nodes/other_1/request/header/Authorization", ADDRESS_REFUSED));
		assertThat(found(result.warnings())).as("the warnings").isEmpty();
	}

	@Test
	void examineGivesAnErrorAtEachHeaderWithASecretForAnotherAddressWhenANodeNames2Secrets() {
		variables.put("mailToken", secretFor("https://mail.example.com:443"));

		CheckResult result = examineNew(WorkflowFixture.withNode("sendMessage_1",
				request("https://chat.example.com/messages", """
						{ "X-Chat": "{#global.chatToken}", "X-Mail": "{#global.mailToken}",
						  "X-Both": "{#global.chatToken} {#global.mailToken}" }
						""")));

		String header = "/draft/nodes/sendMessage_1/request/header/";
		assertThat(found(result.errors())).containsExactlyInAnyOrder(
				new Found("sendMessage_1", header + "X-Mail", ADDRESS_REFUSED),
				new Found("sendMessage_1", header + "X-Both", ADDRESS_REFUSED));
	}

	/** The addresses of a global variable can change after the save of the workflow. */
	@Test
	void examineAndWarningsOfGiveAWarningAtANodeWithoutAChangeWhenItsAddressIsNoAddressOfTheSecret() {
		String other = request("https://api.example.com/messages", CHAT_HEADER);
		ObjectNode stored = workflow(Map.of("sendMessage_1", SEND_MESSAGE, "same_1", other, "changed_1", other));
		ObjectNode sent = workflow(Map.of("sendMessage_1", SEND_MESSAGE, "same_1", other, "changed_1",
				other.replace("/messages", "/reports")));

		CheckResult save = examineChange(sent, stored);
		CheckResult read = WorkflowRules.warningsOf(body(stored), UnaryOperator.identity(), facts);

		Found same = new Found("same_1", "/draft/nodes/same_1/request/header/Authorization", ADDRESS_REFUSED);
		Found changed = new Found("changed_1", "/draft/nodes/changed_1/request/header/Authorization", ADDRESS_REFUSED);
		assertThat(found(save.errors())).as("the errors of the save").containsExactly(changed);
		assertThat(found(save.warnings())).as("the warnings of the save").containsExactly(same);
		assertThat(found(read.errors())).as("the errors of the read").isEmpty();
		assertThat(found(read.warnings())).as("the warnings of the read").containsExactlyInAnyOrder(same, changed);
	}

	/** The header {@code X-Team} holds no secret, but no reference reads a header of this node. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "{#sendMessage_1.rq.header.$.Authorization}", "{#sendMessage_1.rq.header.$.Authorization?}",
			"{#sendMessage_1.rq.header.$['authorization']}", "{#sendMessage_1.rq.header.$}", "{#sendMessage_1.rq.header}",
			"{#sendMessage_1.rq.header.$..*}", "{#sendMessage_1.rq.header.$['X-Team']}",
			"The team {#global.team} has {#sendMessage_1.rq.header.$.Authorization}" })
	void examineGivesAnErrorAtTheTextWhenAReferenceReadsTheHeadersOfANodeWithASecret(String text) {
		CheckResult result = examineNew(workflow(nodes("report_1", reader("\"" + text + "\""))));

		assertThat(found(result.errors())).containsExactly(READER_ERROR);
	}

	/** The last reader goes to an address of the secret, but it must name the global variable and not copy the header. */
	@ParameterizedTest(name = "{1} {0}")
	@MethodSource("placesOfAReference")
	void examineGivesAnErrorAtTheTextWhenEachPlaceOfANodeReadsTheHeaderWithTheSecret(String path, String alias,
			String node) {
		CheckResult result = examineNew(workflow(
				nodes(alias, node.replace(TEXT, "{#sendMessage_1.rq.header.$.Authorization}"))));

		assertThat(found(result.errors()))
			.containsExactly(new Found(alias, "/draft/nodes/" + alias + path, READ_BY_REFERENCE));
	}

	static Stream<Arguments> placesOfAReference() {
		return Stream.of(arguments("/url", "request_1",
				"{ \"type\": \"request\", \"method\": \"GET\", \"url\": \"https://api.example.com/TEXT\" }"),
				arguments("/contentType", "request_1", "{ \"type\": \"request\", \"method\": \"POST\","
						+ " \"url\": \"https://chat.example.com/messages\", \"contentType\": \"text/plain; a=TEXT\" }"),
				arguments("/request/query/key", "operation_1", """
						{ "type": "operation", "connector": "6f1c2a", "method": "GET", "url": "{url}/objects",
						  "request": { "query": { "key": "TEXT" } } }
						"""),
				arguments("/condition", "if_1", "{ \"type\": \"if\", \"condition\": \"TEXT == 'a'\" }"),
				arguments("/items", "loop_1", "{ \"type\": \"loop\", \"items\": \"TEXT\" }"),
				arguments("/inputs/key", "script_1", script("{ \"key\": \"TEXT\" }")),
				arguments("/url/$oc_script/inputs/key", "request_1",
						"{ \"type\": \"request\", \"method\": \"GET\", \"url\": " + scriptInAField("\"TEXT\"") + " }"),
				arguments("/condition/$oc_script/inputs/key", "if_1",
						"{ \"type\": \"if\", \"condition\": " + scriptInAField("\"TEXT\"") + " }"),
				arguments("/request/header/X-Key/$oc_script/inputs/key", "request_1",
						request("https://chat.example.com/messages", "{ \"X-Key\": " + scriptInAField("\"TEXT\"") + " }")),
				arguments("/request/body/list/0/$oc_expr", "request_1",
						reader("{ \"list\": [ { \"$oc_expr\": \"TEXT\" } ] }")),
				arguments("/request/header/Authorization", "request_1",
						request("https://chat.example.com/messages", "{ \"Authorization\": \"TEXT\" }")));
	}

	/** The row has the value of the input {@code token} and the path of the text in it. */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
			"{#global.chatToken}"                                      | ``
			"Bearer {#global.chatToken} of {#global.team}"             | ``
			[ "first", { "a/b": "{#global.chatToken}" } ]              | /1/a~1b
			{ "$oc_expr": "concat('Bearer ', {#global.chatToken})" }   | /$oc_expr
			""")
	void examineGivesAnErrorAtTheTextWhenAnInputOfAScriptNamesASecret(String input, String path) {
		CheckResult result = examineNew(
				WorkflowFixture.withNode("script_1", script("{ \"team\": \"{#global.team}\", \"token\": " + input + " }")));

		assertThat(found(result.errors()))
			.containsExactly(new Found("script_1", "/draft/nodes/script_1/inputs/token" + path, NOT_IN_HEADER));
	}

	/** The global variable can become a secret after the save of the workflow. Only the second script has a change. */
	@Test
	void examineAndWarningsOfGiveAWarningAtAScriptWithoutAChangeWhenItsInputNamesASecret() {
		String script = script("{ \"token\": \"{#global.chatToken}\" }");
		ObjectNode stored = workflow(Map.of("same_1", script, "changed_1", script));
		ObjectNode sent = workflow(Map.of("same_1", script, "changed_1", script.replace("return 5;", "return 6;")));

		CheckResult save = examineChange(sent, stored);
		CheckResult read = WorkflowRules.warningsOf(body(stored), UnaryOperator.identity(), facts);

		Found same = new Found("same_1", "/draft/nodes/same_1/inputs/token", NOT_IN_HEADER);
		Found changed = new Found("changed_1", "/draft/nodes/changed_1/inputs/token", NOT_IN_HEADER);
		assertThat(found(save.errors())).as("the errors of the save").containsExactly(changed);
		assertThat(found(save.warnings())).as("the warnings of the save").containsExactly(same);
		assertThat(found(read.errors())).as("the errors of the read").isEmpty();
		assertThat(found(read.warnings())).as("the warnings of the read").containsExactlyInAnyOrder(same, changed);
	}

	/** The engine replaces no reference in the code, so the text there gives the script no secret. */
	@Test
	void examineGivesNoErrorWhenOnlyTheCodeOfAScriptNamesTheSecret() {
		CheckResult result = examineNew(WorkflowFixture.withNode("script_1",
				script("{ \"team\": \"{#global.team}\" }").replace("return 5;", "return '{#global.chatToken}';")));

		assertThat(found(result.errors())).as("the errors").isEmpty();
		assertThat(found(result.warnings())).as("the warnings")
			.containsExactly(new Found("script_1", "/draft/nodes/script_1/code", "reference-in-code"));
	}

	/** In each raw request with an own address, the address is one of the secret, so only the place is incorrect. */
	@ParameterizedTest(name = "{1} {0}")
	@MethodSource("placesOfAScript")
	void examineGivesOnlySecretNotInHeaderAtTheInputWhenAScriptInAFieldNamesASecret(String path, String alias,
			String node) {
		String input = "/draft/nodes/" + alias + path + "/$oc_script/inputs/key";

		assertThat(found(examineNew(
				WorkflowFixture.withNode(alias, node.replace(TEXT, "\"Bearer {#global.chatToken} of {#global.team}\"")))
			.errors())).as("the secret in a text")
			.containsExactly(new Found(alias, input, NOT_IN_HEADER));
		assertThat(found(examineNew(WorkflowFixture.withNode(alias,
				node.replace(TEXT, "[ 1, { \"$oc_expr\": \"concat('Bearer ', {#global.chatToken})\" } ]")))
			.errors())).as("the secret in an expression")
			.containsExactly(new Found(alias, input + "/1/$oc_expr", NOT_IN_HEADER));
	}

	/** Each node has {@value #TEXT} as the JSON text of the input {@code key}. */
	static Stream<Arguments> placesOfAScript() {
		String script = scriptInAField(TEXT);
		String address = "https://chat.example.com/messages";
		return Stream.of(
				arguments("/request/header/X-Token", "request_1", request(address, "{ \"X-Token\": " + script + " }")),
				arguments("/request/header/X-Token", "operation_1", """
						{ "type": "operation", "connector": "6f1c2a", "method": "GET", "url": "https://chat.example.com/messages",
						  "request": { "header": { "X-Token": SCRIPT } } }
						""".replace("SCRIPT", script)),
				arguments("/request/query/token", "request_1",
						request(address, "{}").replace("\"header\": {}", "\"query\": { \"token\": " + script + " }")),
				arguments("/request/body", "request_1",
						request(address, "{}").replace("\"header\": {}", "\"body\": " + script)),
				arguments("/url", "request_1",
						"{ \"type\": \"request\", \"method\": \"GET\", \"url\": " + script + " }"),
				arguments("/condition", "if_1", "{ \"type\": \"if\", \"condition\": " + script + " }"),
				arguments("/items", "loop_1", "{ \"type\": \"loop\", \"items\": " + script + " }"));
	}

	/** Each script gives an address of the secret at a run, but a save does not run it. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = {
			"{ \"$oc_script\": { \"code\": \"return 'https://chat.example.com/messages';\" } }",
			"{ \"$oc_script\": { \"inputs\": { \"url\": \"https://chat.example.com/messages\" }, \"code\": \"return url;\" } }" })
	void examineGivesOnlySecretAddressRefusedAtTheHeaderWhenTheUrlOfTheNodeIsAScript(String url) {
		String header = "{ \"Authorization\": \"Bearer {#global.chatToken}\", \"X-Team\": \"{#global.team}\" }";

		CheckResult result = examineNew(
				workflow(Map.of("sendMessage_1", SEND_MESSAGE, "other_1", requestWithAScriptAsTheUrl(url, header))));

		assertThat(found(result.errors())).as("the errors")
			.containsExactly(new Found("other_1", "/draft/nodes/other_1/request/header/Authorization", ADDRESS_REFUSED));
		assertThat(found(result.warnings())).as("the warnings").isEmpty();
	}

	/** The global variable can become a secret after the save. A change of the code is a change of the node. */
	@Test
	void examineAndWarningsOfGiveAWarningAtANodeWithoutAChangeWhenAScriptInAFieldBreaksARuleOfTheSecret() {
		String url = requestWithAScriptAsTheUrl("{ \"$oc_script\": { \"code\": \"return 5;\" } }", CHAT_HEADER);
		String header = request("https://chat.example.com/messages",
				"{ \"X-Token\": " + scriptInAField("\"{#global.chatToken}\"") + " }");
		ObjectNode stored = workflow(
				Map.of("sameUrl_1", url, "changedUrl_1", url, "sameHeader_1", header, "changedHeader_1", header));
		ObjectNode sent = workflow(Map.of("sameUrl_1", url, "changedUrl_1", url.replace("return 5;", "return 6;"),
				"sameHeader_1", header, "changedHeader_1", header.replace("return 5;", "return 6;")));

		CheckResult save = examineChange(sent, stored);
		CheckResult read = WorkflowRules.warningsOf(body(stored), UnaryOperator.identity(), facts);

		String authorization = "/request/header/Authorization";
		String token = "/request/header/X-Token/$oc_script/inputs/key";
		Found sameUrl = new Found("sameUrl_1", "/draft/nodes/sameUrl_1" + authorization, ADDRESS_REFUSED);
		Found sameHeader = new Found("sameHeader_1", "/draft/nodes/sameHeader_1" + token, NOT_IN_HEADER);
		Found changedUrl = new Found("changedUrl_1", "/draft/nodes/changedUrl_1" + authorization, ADDRESS_REFUSED);
		Found changedHeader = new Found("changedHeader_1", "/draft/nodes/changedHeader_1" + token, NOT_IN_HEADER);
		assertThat(found(save.errors())).as("the errors of the save")
			.containsExactlyInAnyOrder(changedUrl, changedHeader);
		assertThat(found(save.warnings())).as("the warnings of the save")
			.containsExactlyInAnyOrder(sameUrl, sameHeader);
		assertThat(found(read.errors())).as("the errors of the read").isEmpty();
		assertThat(found(read.warnings())).as("the warnings of the read")
			.containsExactlyInAnyOrder(sameUrl, changedUrl, sameHeader, changedHeader);
	}

	/** The node with the secret is in a LOOP, and the reader is after the LOOP. */
	@Test
	void examineGivesAnErrorAtTheTextWhenAReferenceWithARoundSelectorReadsTheHeaderWithTheSecret() {
		ObjectNode workflow = WorkflowFixture.withEachBlock();
		((ObjectNode) workflow.at("/draft/nodes/notify_1/request")).putObject("header")
			.put("Authorization", "Bearer {#global.chatToken}");
		WorkflowFixture.setRequestBody(workflow, "sendReport_1", "\"{#notify_1[*].rq.header.$.Authorization}\"");

		assertThat(found(examineNew(workflow).errors())).containsExactly(
				new Found("sendReport_1", "/draft/nodes/sendReport_1/request/body", READ_BY_REFERENCE));
	}

	/** Only the last text of the list reads the headers of the node with the secret. */
	@Test
	void examineGivesAnErrorOnlyAtTheTextThatReadsTheHeaderWhenOtherTextsReadOtherParts() {
		Map<String, String> nodes = nodes("plain_1",
				request("https://chat.example.com/messages", "{ \"X-Team\": \"{#global.team}\" }"));
		nodes.put("report_1", reader("""
				[ "{#sendMessage_1.rq.body.$.text}", "{#sendMessage_1.rq.query.$.team}", "{#sendMessage_1.rs.status}",
				  "{#sendMessage_1.rs.header.$.Authorization}", "{#sendMessage_1.rs.body.$.id}",
				  "{#plain_1.rq.header.$['X-Team']}", "{#webhook.header.$.Authorization}",
				  "{##sendMessage_1.rq.header.$.Authorization}", "{#sendMessage_1.rq.header.$.Authorization}" ]
				"""));

		CheckResult result = examineNew(workflow(nodes));

		assertThat(found(result.errors())).containsExactly(
				new Found("report_1", "/draft/nodes/report_1/request/body/8", READ_BY_REFERENCE));
	}

	/** Only the order says which node runs first, so an HTTP client can write the reader before the node that it reads. */
	@Test
	void examineGivesAnErrorAtTheTextWhenTheReaderIsInTheBodyBeforeTheNodeWithTheSecret() {
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("report_1", reader("\"{#sendMessage_1.rq.header.$.Authorization}\""));
		nodes.put("sendMessage_1", SEND_MESSAGE);
		ObjectNode workflow = workflow(nodes);
		ArrayNode order = workflow.withArray("/draft/order");
		order.add(order.remove(0));

		CheckResult result = examineNew(workflow);

		assertThat(found(result.errors())).containsExactly(READER_ERROR);
	}

	/** Each other error of a global variable is only a warning at a node without a change. */
	@Test
	void examineGivesTheErrorOfTheReadWhenNoNodeHasAChange() {
		ObjectNode workflow = workflow(
				nodes("report_1", reader("\"{#sendMessage_1.rq.header.$.Authorization}\"")));

		CheckResult result = examineChange(workflow, workflow);

		assertThat(found(result.errors())).as("the errors").containsExactly(READER_ERROR);
		assertThat(found(result.warnings())).as("the warnings").isEmpty();
	}

	/** The stored header still holds the secret after the OpenCelium user loses {@code execute}. */
	@Test
	void examineGivesTheErrorOfTheReadWhenNoNodeHasAChangeAndTheSecretIsNotUsable() {
		variables.put("chatToken", new VariableFacts(false, false, true, Set.of()));
		ObjectNode workflow = workflow(
				nodes("report_1", reader("\"{#sendMessage_1.rq.header.$.Authorization}\"")));

		CheckResult result = examineChange(workflow, workflow);

		assertThat(found(result.errors())).as("the errors").containsExactly(READER_ERROR);
		assertThat(found(result.warnings())).as("the warnings").containsExactly(
				new Found("sendMessage_1", "/draft/nodes/sendMessage_1/request/header/Authorization", NOT_USABLE));
	}

	/**
	 * The reader is new. An error at its second or third text would show an OpenCelium user without {@code execute} that
	 * a name is secret, for a name that no stored node holds.
	 */
	@Test
	void examineGivesTheErrorOfTheReadOnlyForTheNodeWithoutAChangeWhenTheSecretIsNotUsable() {
		variables.put("chatToken", new VariableFacts(false, false, true, Set.of()));
		Map<String, String> nodes = nodes("changed_1", SEND_MESSAGE);
		ObjectNode stored = workflow(nodes);
		nodes.put("changed_1", SEND_MESSAGE.replace("/messages", "/reports"));
		nodes.put("new_1", SEND_MESSAGE);
		nodes.put("report_1", reader("""
				[ "{#sendMessage_1.rq.header.$.Authorization}", "{#changed_1.rq.header.$.Authorization}",
				  "{#new_1.rq.header.$.Authorization}" ]
				"""));

		CheckResult result = examineChange(workflow(nodes), stored);

		assertThat(found(result.errors())).as("the errors").containsExactlyInAnyOrder(
				new Found("changed_1", "/draft/nodes/changed_1/request/header/Authorization", NOT_USABLE),
				new Found("new_1", "/draft/nodes/new_1/request/header/Authorization", NOT_USABLE),
				new Found("report_1", "/draft/nodes/report_1/request/body/0", READ_BY_REFERENCE));
		assertThat(found(result.warnings())).as("the warnings").containsExactly(
				new Found("sendMessage_1", "/draft/nodes/sendMessage_1/request/header/Authorization", NOT_USABLE));
	}

	/** The header {@code X-Team} carries no credential. */
	@Test
	void examineAndWarningsOfGiveAWarningAtEachCredentialHeaderWhenItNamesAGlobalVariableThatIsNotSecret() {
		String header = """
				{ "authorization": "Bearer {#global.token}", "Proxy-Authorization": "Basic {#global.token}",
				  "COOKIE": "team={#global.team}; id={#global.token}", "X-Team": "{#global.team}" }
				""";
		ObjectNode workflow = workflow(Map.of("request_1", request("https://api.example.com/tickets", header),
				"operation_1", """
						{ "type": "operation", "connector": "6f1c2a", "method": "GET", "url": "{url}/objects",
						  "request": { "header": HEADER } }
						""".replace("HEADER", header)));
		List<Found> expected = Stream.of("request_1", "operation_1")
			.flatMap(alias -> Stream.of("authorization", "Proxy-Authorization", "COOKIE")
				.map(name -> new Found(alias, "/draft/nodes/" + alias + "/request/header/" + name,
						CREDENTIAL_NOT_SECRET)))
			.toList();

		CheckResult make = examineNew(workflow);
		CheckResult read = WorkflowRules.warningsOf(body(workflow), UnaryOperator.identity(), facts);

		assertThat(found(make.errors())).as("the errors of the make").isEmpty();
		assertThat(found(make.warnings())).as("the warnings of the make")
			.containsExactlyInAnyOrderElementsOf(expected);
		assertThat(found(read.errors())).as("the errors of the read").isEmpty();
		assertThat(found(read.warnings())).as("the warnings of the read")
			.containsExactlyInAnyOrderElementsOf(expected);
	}

	/** The facts of a global variable that is not usable do not tell that it is not secret. */
	@Test
	void examineGivesTheWarningOnlyAtTheTextWithTheUsableNameWhenCredentialHeadersNameOtherDataToo() {
		variables.put("unknown", new VariableFacts(false, false, false, Set.of()));

		CheckResult result = examineNew(WorkflowFixture.withNode("sendMessage_1",
				request("https://chat.example.com/messages", """
						{ "Authorization": [ "Bearer {#global.chatToken}", "Bearer {#global.token}" ],
						  "Proxy-Authorization": "{#webhook.header.$.Authorization}", "Cookie": "{#global.unknown}" }
						""")));

		String header = "/draft/nodes/sendMessage_1/request/header/";
		assertThat(found(result.errors())).as("the errors")
			.containsExactly(new Found("sendMessage_1", header + "Cookie", NOT_USABLE));
		assertThat(found(result.warnings())).as("the warnings")
			.containsExactly(new Found("sendMessage_1", header + "Authorization/1", CREDENTIAL_NOT_SECRET));
	}

	/**
	 * Each warning has the 90 keys of 50,000 characters around its text in its path. The first path alone is over the
	 * limit of the paths of 1 response, so the rules must not build the other 99.
	 */
	@Test
	void examineGives1WarningWithinTheMemoryLimitWhenLongKeysAreAround100Warnings() {
		String texts = "[" + String.join(",", Collections.nCopies(100, "\"{#global.token}\"")) + "]";
		String longKey = "{\"" + "k".repeat(50_000) + "\":";
		WorkflowBody workflow = body(WorkflowFixture.withNode("sendMessage_1", request("https://chat.example.com/messages",
				"{ \"Authorization\": " + longKey.repeat(90) + texts + "}".repeat(90) + " }")));
		ThreadMXBean threads = (ThreadMXBean) ManagementFactory.getThreadMXBean();
		assertThat(threads.isThreadAllocatedMemoryEnabled()).as("the count of the allocated bytes of a thread").isTrue();
		long allocatedBefore = threads.getCurrentThreadAllocatedBytes();

		CheckResult result = WorkflowRules.examine(workflow, Map.of(), UnaryOperator.identity(), facts);

		assertThat(threads.getCurrentThreadAllocatedBytes() - allocatedBefore).as("the bytes that the rules allocated")
			.isLessThan(100_000_000L);
		assertThat(result.errors()).as("the errors").isEmpty();
		assertThat(result.warnings()).as("the warnings")
			.singleElement()
			.satisfies(warning -> assertThat(warning.code().code()).isEqualTo(CREDENTIAL_NOT_SECRET));
	}

	/** Examines the workflow of a make, in which each node is new and each connector is usable. */
	private CheckResult examineNew(ObjectNode workflow) {
		return WorkflowRules.examine(body(workflow), Map.of(), UnaryOperator.identity(), facts);
	}

	private CheckResult examineChange(ObjectNode sent, ObjectNode stored) {
		return WorkflowRules.examine(body(sent), nodesOf(stored), UnaryOperator.identity(), facts);
	}

	/** @param addresses each address as the global variables give it, with its port */
	private static VariableFacts secretFor(String... addresses) {
		return new VariableFacts(true, true, true, Set.of(addresses), Set.of());
	}

	private static ObjectNode workflow(Map<String, String> nodes) {
		return WorkflowFixture.withNodes(nodes);
	}

	/** The node {@code sendMessage_1} with the secret global variable, and 1 node after it in the order. */
	private static Map<String, String> nodes(String alias, String node) {
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("sendMessage_1", SEND_MESSAGE);
		nodes.put(alias, node);
		return nodes;
	}

	/** @param header the JSON text of the headers of the raw request */
	private static String request(String url, String header) {
		return "{ \"type\": \"request\", \"method\": \"POST\", \"url\": \"" + url + "\", \"request\": { \"header\": "
				+ header + " } }";
	}

	/** @param inputs the JSON text of the inputs of the script node */
	private static String script(String inputs) {
		return "{ \"type\": \"script\", \"inputs\": " + inputs + ", \"code\": \"return 5;\" }";
	}

	/** @param input the JSON text of the input {@code key} of a script in a field of a node */
	private static String scriptInAField(String input) {
		return "{ \"$oc_script\": { \"inputs\": { \"key\": " + input + " }, \"code\": \"return 5;\" } }";
	}

	/**
	 * @param url    the JSON text of the script
	 * @param header the JSON text of the headers of the raw request
	 */
	private static String requestWithAScriptAsTheUrl(String url, String header) {
		return request("URL", header).replace("\"URL\"", url);
	}

	/** @param body the JSON text of the body of the raw request */
	private static String reader(String body) {
		return "{ \"type\": \"request\", \"method\": \"POST\", \"url\": \"https://api.example.com/reports\","
				+ " \"request\": { \"body\": " + body + " } }";
	}

	private static WorkflowBody body(ObjectNode workflow) {
		return WorkflowBody.parse(workflow.toString().getBytes(UTF_8)).orElseThrow();
	}

	/** The nodes of the workflow by alias, each as the JSON value that a read of the database gives. */
	@SuppressWarnings("unchecked")
	private static Map<String, Object> nodesOf(ObjectNode workflow) {
		return (Map<String, Object>) ((Map<String, Object>) body(workflow).fields().get("draft")).get("nodes");
	}

	private static List<Found> found(List<Finding> findings) {
		return findings.stream()
			.map(finding -> new Found(finding.alias(), finding.path(), finding.code().code()))
			.toList();
	}

	/** An error or a warning with the text of its code, as a response gives it. */
	private record Found(String alias, String path, String code) {

	}

}
