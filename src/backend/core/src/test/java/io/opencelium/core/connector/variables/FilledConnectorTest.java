package io.opencelium.core.connector.variables;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.core.invoker.items.InvokerItem;
import io.opencelium.core.invoker.items.ItemAccess;
import io.opencelium.core.variables.connectors.ConnectorGlobalVariable;

import static org.assertj.core.api.Assertions.assertThat;

class FilledConnectorTest {

	private static final List<InvokerItem> ITEMS = List.of(new InvokerItem("url", ItemAccess.PUBLIC, true, null),
			new InvokerItem("label", ItemAccess.PUBLIC, false, null),
			new InvokerItem("apiKey", ItemAccess.PROTECTED, false, null));

	private static final String TEXT_LIKE_A_REFERENCE = "{#global.host} {#global.desk.$.url} {url} \\{label} {##";

	private static final Map<String, ConnectorGlobalVariable> ANSWERS = Map.of("host",
			new ConnectorGlobalVariable.Text("desk.example.org", ""), "port", new ConnectorGlobalVariable.Text("8443", ""),
			"confusing", new ConnectorGlobalVariable.Text(TEXT_LIKE_A_REFERENCE, ""), "gone",
			new ConnectorGlobalVariable.NotUsable());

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

	@Test
	void ofLeavesOutTheTextOfAProtectedItemWhenItHasNoReference() {
		FilledConnector result = fill(Map.of("url", "https://{#global.host}", "apiKey", "Key-" + UUID.randomUUID()));

		assertThat(publicValuesOf(result)).isEqualTo(Map.of("url", "https://desk.example.org"));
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

		assertThat(publicValuesOf(
				FilledConnector.of(items, Map.of("url", "https://{#global.host}", "label", "{#global.gone}"), ANSWERS)))
			.isEqualTo(Map.of("url", "https://desk.example.org"));
	}

	/// The 2 values have 16 and 4 characters.
	@Test
	void ofGivesNoValueAboveTheLimitAndStillNamesABrokenReferenceAfterIt() {
		Map<String, String> texts = Map.of("url", "{#global.host}", "label", "{#global.port}");
		Map<String, String> withABrokenReference = Map.of("url", "{#global.host}", "label", "{#global.gone}");

		assertThat(publicValuesOf(FilledConnector.of(ITEMS, texts, ANSWERS, 20))).hasSize(2);
		assertThat(FilledConnector.of(ITEMS, texts, ANSWERS, 19)).isEqualTo(new FilledConnector.AboveLimit());
		assertThat(FilledConnector.of(ITEMS, withABrokenReference, ANSWERS, -1))
			.isEqualTo(new FilledConnector.Refused("label", "gone"));
	}

	/// The value of a global variable can be private, and a log line can show the text of a record.
	@Test
	void toStringShowsNoValueWhenAConnectorIsFilled() {
		assertThat(new FilledConnector.Filled(Map.of("url", "private-value")).toString())
			.doesNotContain("private-value");
	}

	private static FilledConnector fill(Map<String, String> texts) {
		return FilledConnector.of(ITEMS, texts, ANSWERS);
	}

	private static Map<String, String> publicValuesOf(FilledConnector result) {
		assertThat(result).isInstanceOf(FilledConnector.Filled.class);
		return ((FilledConnector.Filled) result).publicValues();
	}

}
