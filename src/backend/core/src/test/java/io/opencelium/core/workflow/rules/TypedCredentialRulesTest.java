package io.opencelium.core.workflow.rules;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.assertj.core.groups.Tuple;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

class TypedCredentialRulesTest {

	private static final String CODE = "possible-credential";

	private static final String BODY_PATH = "/draft/nodes/request_1/request/body/";

	private static final String URL = "https://api.example.com/tickets";

	@ParameterizedTest(name = "{1}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', value = {
			"{ \"header\": { \"X-Api-Key\": \"abc\" } }; header/X-Api-Key",
			"{ \"query\": { \"api_key\": \"abc\", \"state\": \"new\" } }; query/api_key",
			"{ \"body\": { \"title\": \"New\", \"password\": \"abc\" } }; body/password",
			"{ \"body\": { \"login\": { \"user\": \"anna\", \"password\": \"abc\" } } }; body/login/password",
			"{ \"body\": { \"users\": [ { \"name\": \"anna\" }, { \"password\": \"abc\" } ] } }; body/users/1/password",
			"{ \"body\": [ { \"password\": \"abc\" } ] }; body/0/password" })
	void warningsOfNamesTheFieldWhenAValueOfTheRequestIsTyped(String request, String path) {
		assertThat(warningsIn(withRequest(request)))
			.containsExactly(tuple("request_1", "/draft/nodes/request_1/request/" + path, CODE));
	}

	@Test
	void warningsOfNamesTheAliasOfEachNodeWhenAnOperationAndARequestHaveATypedValue() {
		String request = "\"request\": { \"header\": { \"X-Api-Key\": \"abc\" } }";
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("getTickets_1", "{ \"type\": \"operation\", \"connector\": \"6f1c2a\", \"method\": \"GET\","
				+ " \"url\": \"{url}/tickets\", " + request + " }");
		nodes.put("notify_1", "{ \"type\": \"request\", \"method\": \"POST\", \"url\": \"" + URL + "\", " + request + " }");

		assertThat(warningsIn(WorkflowFixture.withNodes(nodes))).containsExactlyInAnyOrder(
				tuple("getTickets_1", "/draft/nodes/getTickets_1/request/header/X-Api-Key", CODE),
				tuple("notify_1", "/draft/nodes/notify_1/request/header/X-Api-Key", CODE));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "password", "userPasswd", "pwd", "Passphrase", "PASS-PHRASE", "client_secret", "accessToken",
			"credentials", "X-Api-Key", "API KEY", "access.key", "privateKey", "Ocp-Apim-Subscription-Key" })
	void warningsOfNamesTheFieldWhenItsNameContainsAWordOfACredential(String name) {
		assertThat(warningsIn(withBody(name, "\"abc\""))).containsExactly(tuple("request_1", BODY_PATH + name, CODE));
	}

	/// In the Turkish locale, the lower case of `I` is the dotless `ı`.
	@Test
	void warningsOfNamesTheFieldWhenTheDefaultLocaleIsTurkishAndTheNameHasACapitalI() {
		Locale before = Locale.getDefault();
		try {
			Locale.setDefault(Locale.forLanguageTag("tr-TR"));

			assertThat(warningsIn(withBody("API_KEY", "\"abc\"")))
				.containsExactly(tuple("request_1", BODY_PATH + "API_KEY", CODE));
		}
		finally {
			Locale.setDefault(before);
		}
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "author", "X-Request-Id", "pass", "key", "api", "api:key" })
	void warningsOfGivesNoWarningWhenTheNameContainsNoWordOfACredential(String name) {
		assertThat(warningsIn(withBody(name, "\"abc\""))).isEmpty();
	}

	/// `{##` gives the text `{#`, so it starts no reference.
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "5", "0", "1.50", "\"a\"", "\" \"", "\"Bearer abc\"", "\"{##global.apiKey}\"" })
	void warningsOfNamesTheFieldWhenTheValueIsANumberOrATextWithoutAReference(String value) {
		assertThat(warningsIn(withBody("apiKey", value)))
			.containsExactly(tuple("request_1", BODY_PATH + "apiKey", CODE));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "\"\"", "null", "true", "false", "{}", "[]", "\"{#global.apiKey}\"",
			"\"Bearer {#global.apiKey}\"", "{ \"$oc_expr\": \"{#global.apiKey} orElse 'none'\" }",
			"{ \"$oc_expr\": \"'abc'\" }", "[ \"abc\" ]" })
	void warningsOfGivesNoWarningWhenTheValueIsEmptyHasAReferenceOrIsNoTextAndNoNumber(String value) {
		assertThat(warningsIn(withBody("apiKey", value))).isEmpty();
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "{token}", "Bearer {token}" })
	void warningsOfGivesNoWarningWhenAValueOfAnOperationHasAPlaceholder(String value) {
		ObjectNode workflow = WorkflowFixture.withNode("getTickets_1", """
				{ "type": "operation", "connector": "6f1c2a", "method": "GET", "url": "{url}/tickets",
				  "request": { "header": { "X-Access-Token": "VALUE" } } }
				""".replace("VALUE", value));

		assertThat(warningsIn(workflow)).isEmpty();
	}

	/// Only an `operation` node has placeholders, so the braces in a `request` node are plain text.
	@Test
	void warningsOfNamesTheHeaderWhenAValueOfARequestHasTheFormOfAPlaceholder() {
		assertThat(warningsIn(withRequest("{ \"header\": { \"X-Access-Token\": \"{token}\" } }")))
			.containsExactly(tuple("request_1", "/draft/nodes/request_1/request/header/X-Access-Token", CODE));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { URL + "?api_key=abc", URL + "?state=new&access_token=abc#top", URL + "?token={token}",
			URL + "?state={#webhook.body.$.state}&token=abc", "{#webhook.body.$.url}/tickets?token=abc" })
	void warningsOfNamesTheUrlWhenAParameterInItsQueryIsTyped(String url) {
		assertThat(warningsIn(withUrl(url))).containsExactly(tuple("request_1", "/draft/nodes/request_1/url", CODE));
	}

	/// The last URL has the word and the separators only in the path of a reference.
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { URL, URL + "?state=new", URL + "?token={#global.apiToken}", URL + "?token=", URL + "?token",
			"https://api.example.com/token/abc?state=new", URL + "#token=abc",
			URL + "?state={#webhook.body.$['a&token=b']}" })
	void warningsOfGivesNoWarningWhenTheQueryOfTheUrlHasNoTypedCredential(String url) {
		assertThat(warningsIn(withUrl(url))).isEmpty();
	}

	@Test
	void warningsOfNamesOnlyTheTypedParameterWhenTheUrlOfAnotherOperationHasAPlaceholder() {
		String operation = "{ \"type\": \"operation\", \"connector\": \"6f1c2a\", \"method\": \"GET\", \"url\": \"%s\" }";
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("getTickets_1", operation.formatted("{url}/tickets?token={token}"));
		nodes.put("getUsers_1", operation.formatted("{url}/users?token=abc"));

		assertThat(warningsIn(WorkflowFixture.withNodes(nodes)))
			.containsExactly(tuple("getUsers_1", "/draft/nodes/getUsers_1/url", CODE));
	}

	@Test
	void warningsOfGivesNoWarningWhenOnlyAPathACodeAConditionAndTheLayoutHaveTheName() {
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("getToken_1", """
				{ "type": "request", "name": "password", "method": "GET", "url": "https://api.example.com/tokens/:token",
				  "request": { "path": { "token": "abc" } } }
				""");
		nodes.put("script_1", "{ \"type\": \"script\", \"code\": \"const password = 'abc'; return password;\" }");
		nodes.put("if_1", "{ \"type\": \"if\", \"condition\": \"'password' == 'abc'\" }");
		ObjectNode workflow = WorkflowFixture.withNodes(nodes);
		((ObjectNode) workflow.get("draft")).putObject("layout").put("password", "abc");

		assertThat(warningsIn(workflow)).isEmpty();
	}

	@Test
	void warningsOfGivesNoErrorAndNoValueInTheMessageWhenAValueIsTyped() {
		CheckResult result = warningsOf(withBody("apiKey", "\"typed-value-7c1e\""));

		assertThat(result.errors()).isEmpty();
		assertThat(result.warnings()).singleElement()
			.satisfies(warning -> assertThat(warning.message()).isNotBlank().doesNotContain("typed-value-7c1e"));
	}

	@Test
	void warningsOfGives100WarningsWhenMoreValuesAreTyped() {
		String fields = IntStream.rangeClosed(1, 101)
			.mapToObj(i -> "\"token_" + i + "\": \"abc\"")
			.collect(Collectors.joining(", ", "{ ", " }"));

		assertThat(warningsOf(withRequest("{ \"body\": " + fields + " }")).warnings()).hasSize(100);
	}

	/// Each path has 40,044 to 40,046 characters: 24 paths are below 1,000,000 characters, and the 25th goes above it.
	@Test
	void warningsOfGives25WarningsWhenTheirPathsThenHaveMoreThan1000000Characters() {
		String fields = IntStream.rangeClosed(1, 100)
			.mapToObj(i -> "\"token_" + i + "\": \"abc\"")
			.collect(Collectors.joining(", ", "{ ", " }"));

		CheckResult result = warningsOf(
				withRequest("{ \"body\": { \"" + "k".repeat(40_000) + "\": " + fields + " } }"));

		assertThat(result.warnings()).hasSize(25);
	}

	private static List<Tuple> warningsIn(ObjectNode workflow) {
		return warningsOf(workflow).warnings()
			.stream()
			.map(warning -> tuple(warning.alias(), warning.path(), warning.code().code()))
			.toList();
	}

	private static CheckResult warningsOf(ObjectNode workflow) {
		return TypedCredentialRules.warningsOf(WorkflowRequests.fieldsOf(workflow.get("draft").toString()));
	}

	private static ObjectNode withBody(String name, String value) {
		return withRequest("{ \"body\": { \"" + name + "\": " + value + " } }");
	}

	private static ObjectNode withRequest(String request) {
		return WorkflowFixture.withNode("request_1",
				"{ \"type\": \"request\", \"method\": \"POST\", \"url\": \"" + URL + "\", \"request\": " + request + " }");
	}

	private static ObjectNode withUrl(String url) {
		return WorkflowFixture.withNode("request_1",
				"{ \"type\": \"request\", \"method\": \"GET\", \"url\": \"" + url + "\" }");
	}

}
