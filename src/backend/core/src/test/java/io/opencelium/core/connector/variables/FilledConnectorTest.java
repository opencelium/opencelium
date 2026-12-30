package io.opencelium.core.connector.variables;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.common.secret.SecretReference;
import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.invoker.items.InvokerItem;
import io.opencelium.core.invoker.items.ItemAccess;
import io.opencelium.core.proxy.ProxyMode;
import io.opencelium.core.variables.connectors.ConnectorGlobalVariable;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

class FilledConnectorTest {

	private static final List<InvokerItem> ITEMS = List.of(new InvokerItem("url", ItemAccess.PUBLIC, true, null),
			new InvokerItem("label", ItemAccess.PUBLIC, false, null),
			new InvokerItem("apiKey", ItemAccess.PROTECTED, false, null),
			new InvokerItem("token", ItemAccess.PROTECTED, false, null));

	private static final String TEXT_LIKE_A_REFERENCE = "{#global.host} {#global.desk.$.url} {url} \\{label} {##";

	private static final String DESK = "https://desk.example.com:443";

	private static final String LOGIN = "https://login.example.com:443";

	private static final String FILES = "https://files.example.com:443";

	private static final String WITHOUT_TLS = "http://desk.example.com:80";

	private static final SecretReference DESK_SECRET = new SecretReference(TenantId.of("tenant-a"), "secret-1");

	private static final SecretReference FILES_SECRET = new SecretReference(TenantId.of("tenant-a"), "secret-2");

	private static final Map<String, ConnectorGlobalVariable> ANSWERS = Map.of("host",
			new ConnectorGlobalVariable.Text("desk.example.org", ""), "port", new ConnectorGlobalVariable.Text("8443", ""),
			"confusing", new ConnectorGlobalVariable.Text(TEXT_LIKE_A_REFERENCE, ""), "gone",
			new ConnectorGlobalVariable.NotUsable(), "deskApiKey",
			new ConnectorGlobalVariable.Secret(DESK_SECRET, Set.of(DESK, LOGIN, WITHOUT_TLS), ""), "filesToken",
			new ConnectorGlobalVariable.Secret(FILES_SECRET, Set.of(DESK, FILES), ""));

	private static final ConnectionFields CONNECTION = new ConnectionFields(true, ProxyMode.INHERIT, List.of(DESK));

	private static final ConnectionFields WITHOUT_TLS_CERTIFICATE_CHECK = new ConnectionFields(false,
			ProxyMode.INHERIT, List.of(DESK));

	private static final ConnectionFields HTTP_BEHIND_AN_OWN_PROXY = new ConnectionFields(true, ProxyMode.OWN,
			List.of(DESK, WITHOUT_TLS));

	@ParameterizedTest
	@CsvSource(delimiter = '|', textBlock = """
			{#global.host}                                 | desk.example.org
			https://{#global.host}:{#global.port}/api      | https://desk.example.org:8443/api
			{#global.host}/{#global.host}                  | desk.example.org/desk.example.org
			{#login.body.$.id}{##global.port}{#global.port} | {#login.body.$.id}{##global.port}8443
			https://desk.example.com/{eu:1}                | https://desk.example.com/{eu:1}
			""")
	void ofPutsInEachValueAndKeepsTheTextAroundItWhenAPublicItemHasAText(String text, String filled) {
		assertThat(publicValuesOf(fill(Map.of("url", text, "label", "Port {#global.port}"))))
			.isEqualTo(Map.of("url", filled, "label", "Port 8443"));
	}

	@Test
	void ofReplacesNothingInAValueWhenTheValueLooksLikeAReferenceOrAPlaceholder() {
		assertThat(publicValuesOf(fill(Map.of("label", "a {#global.confusing} b"))))
			.isEqualTo(Map.of("label", "a " + TEXT_LIKE_A_REFERENCE + " b"));
	}

	@Test
	void ofNamesTheItemAndTheGlobalVariableWhenTheConnectorOwnerCannotUseOneOfTheGlobalVariables() {
		FilledConnector result = fill(
				Map.of("url", "https://{#global.host}", "label", "{#global.port} {#global.gone} {#global.host}"));

		assertThat(result).isEqualTo(new FilledConnector.Refused("label", "gone"));
	}

	/// A connector document that is older than the rules of the references can have such a text.
	@ParameterizedTest
	@ValueSource(strings = { "{#global.host.$.name}", "{#global.host", "{#global.}", "{#global.port}{#global.host" })
	void ofRefusesTheItemWhenItsTextHasAnIncorrectReference(String text) {
		FilledConnector result = fill(Map.of("url", text, "label", "{#global.port}"));

		assertThat(result).isEqualTo(new FilledConnector.Refused("url", null));
	}

	/// The item was public when the connector got the text. A global variable that is not secret is not permitted in a
	/// protected item.
	@Test
	void ofRefusesTheItemWhenAnItemThatIsProtectedNowHasAReferenceToAUsableGlobalVariable() {
		FilledConnector result = fill(Map.of("url", "https://{#global.host}", "apiKey", "{#global.port}"));

		assertThat(result).isEqualTo(new FilledConnector.Refused("apiKey", "port"));
	}

	/// The first item was protected when the connector got the text. No public value may ever hold the secret.
	@ParameterizedTest
	@CsvSource(delimiter = '|', textBlock = """
			label  | {#global.deskApiKey}
			label  | Key {#global.deskApiKey}
			apiKey | Bearer {#global.deskApiKey}
			apiKey | {#global.deskApiKey}{#global.deskApiKey}
			""")
	void ofRefusesTheItemWhenASecretIsInAPublicItemOrHasOtherTextAroundIt(String item, String text) {
		assertThat(fill(Map.of("url", "https://{#global.host}", item, text)))
			.isEqualTo(new FilledConnector.Refused(item, "deskApiKey"));
	}

	@Test
	void ofGivesTheSecretOfEachGlobalVariableByItemAndNoPublicValueWhenProtectedItemsHaveAReference() {
		FilledConnector.Filled filled = filledOf(fill(Map.of("url", "https://{#global.host}", "apiKey",
				"{#global.deskApiKey}", "token", "{#global.filesToken}")));

		assertThat(filled.secrets()).isEqualTo(Map.of("apiKey", DESK_SECRET, "token", FILES_SECRET));
		assertThat(filled.publicValues()).isEqualTo(Map.of("url", "https://desk.example.org"));
	}

	@Test
	void ofLeavesOutTheTextOfAProtectedItemWhenItHasNoReference() {
		FilledConnector.Filled filled = filledOf(
				fill(Map.of("url", "https://{#global.host}", "apiKey", "Key-" + UUID.randomUUID())));

		assertThat(filled.publicValues()).isEqualTo(Map.of("url", "https://desk.example.org"));
		assertThat(filled.secrets()).isEmpty();
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("connectorsWithSecrets")
	void ofGivesOnlyTheAcceptedAddressesThatEachSecretHasWhenAConnectorHasSecrets(String description,
			Map<String, String> texts, Set<String> addresses) {
		ConnectionFields connection = new ConnectionFields(true, ProxyMode.INHERIT, List.of(DESK, LOGIN, FILES));

		assertThat(filledOf(fill(texts, connection)).addresses()).as(description).isEqualTo(addresses);
	}

	static Stream<Arguments> connectorsWithSecrets() {
		return Stream.of(arguments("no secret", Map.of("label", "{#global.port}"), Set.of(DESK, LOGIN, FILES)),
				arguments("1 secret", Map.of("apiKey", "{#global.deskApiKey}"), Set.of(DESK, LOGIN)),
				arguments("2 secrets", Map.of("apiKey", "{#global.deskApiKey}", "token", "{#global.filesToken}"),
						Set.of(DESK)));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("connectionsThatAProxyOrAnotherServerCanRead")
	void ofNamesTheItemAndTheGlobalVariableOnlyForASecretWhenTheConnectionBreaksAProtectionRule(String description,
			ConnectionFields connection) {
		assertThat(fill(Map.of("label", "{#global.port}", "apiKey", "{#global.deskApiKey}"), connection))
			.as(description).isEqualTo(new FilledConnector.Refused("apiKey", "deskApiKey"));
		assertThat(publicValuesOf(fill(Map.of("label", "{#global.port}"), connection)))
			.as("the same connection without a secret").isEqualTo(Map.of("label", "8443"));
	}

	static Stream<Arguments> connectionsThatAProxyOrAnotherServerCanRead() {
		return Stream.of(arguments("no TLS certificate check", WITHOUT_TLS_CERTIFICATE_CHECK),
				arguments("an http address behind an own proxy", HTTP_BEHIND_AN_OWN_PROXY));
	}

	/// The order of the items of the invoker counts, so the texts have the opposite order here.
	@Test
	void ofAccepts100ReferencesAndNamesTheItemWithTheReference101WhenTheReferencesAreIn2Items() {
		String fifty = "{#global.port}".repeat(50);
		Map<String, String> withOneTooMany = new LinkedHashMap<>();
		withOneTooMany.put("label", fifty);
		withOneTooMany.put("url", fifty + "{#global.port}");

		assertThat(publicValuesOf(fill(Map.of("url", fifty, "label", fifty))))
			.isEqualTo(Map.of("url", "8443".repeat(50), "label", "8443".repeat(50)));
		assertThat(fill(withOneTooMany)).isEqualTo(new FilledConnector.Refused("label", "port"));
	}

	/// The item was public when the connector got the text. No request uses the text of a private item.
	@Test
	void ofIgnoresTheTextOfAnItemThatIsPrivateNowWhenItHasAReferenceToAnUnusableGlobalVariable() {
		List<InvokerItem> items = List.of(new InvokerItem("url", ItemAccess.PUBLIC, true, null),
				new InvokerItem("label", ItemAccess.PRIVATE, false, null));

		assertThat(publicValuesOf(FilledConnector.of(items,
				Map.of("url", "https://{#global.host}", "label", "{#global.gone}"), CONNECTION, ANSWERS, Long.MAX_VALUE)))
			.isEqualTo(Map.of("url", "https://desk.example.org"));
	}

	/// The 2 values have 16 and 4 characters.
	@Test
	void ofGivesNoValueAboveTheLimitAndStillNamesABrokenRuleAfterIt() {
		Map<String, String> texts = Map.of("url", "{#global.host}", "label", "{#global.port}");
		Map<String, String> withABrokenReference = Map.of("url", "{#global.host}", "label", "{#global.gone}");
		Map<String, String> withASecret = Map.of("url", "{#global.host}", "apiKey", "{#global.deskApiKey}");

		assertThat(publicValuesOf(FilledConnector.of(ITEMS, texts, CONNECTION, ANSWERS, 20))).hasSize(2);
		assertThat(FilledConnector.of(ITEMS, texts, CONNECTION, ANSWERS, 19))
			.isEqualTo(new FilledConnector.AboveLimit());
		assertThat(FilledConnector.of(ITEMS, withABrokenReference, CONNECTION, ANSWERS, -1))
			.isEqualTo(new FilledConnector.Refused("label", "gone"));
		assertThat(FilledConnector.of(ITEMS, withASecret, WITHOUT_TLS_CERTIFICATE_CHECK, ANSWERS, -1))
			.isEqualTo(new FilledConnector.Refused("apiKey", "deskApiKey"));
	}

	/// The value of a global variable can be private, and a log line can show the text of a record.
	@Test
	void toStringShowsNoValueAndNoSecretReferenceWhenAConnectorIsFilled() {
		assertThat(fill(Map.of("url", "{#global.host}", "apiKey", "{#global.deskApiKey}")).toString())
			.contains("Filled")
			.doesNotContain("desk.example", "secret-1");
	}

	private static FilledConnector fill(Map<String, String> texts) {
		return fill(texts, CONNECTION);
	}

	private static FilledConnector fill(Map<String, String> texts, ConnectionFields connection) {
		return FilledConnector.of(ITEMS, texts, connection, ANSWERS, Long.MAX_VALUE);
	}

	private static Map<String, String> publicValuesOf(FilledConnector result) {
		return filledOf(result).publicValues();
	}

	private static FilledConnector.Filled filledOf(FilledConnector result) {
		assertThat(result).isInstanceOf(FilledConnector.Filled.class);
		return (FilledConnector.Filled) result;
	}

}
