package io.opencelium.core.connector.variables;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import io.opencelium.common.secret.SecretReference;
import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.connector.values.TextsAfterRequest;
import io.opencelium.core.connector.values.ValueError;
import io.opencelium.core.connector.values.ValueProblem;
import io.opencelium.core.invoker.items.InvokerItem;
import io.opencelium.core.invoker.items.ItemAccess;
import io.opencelium.core.variables.connectors.ConnectorGlobalVariable;
import io.opencelium.core.variables.connectors.ConnectorGlobalVariables;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.mock;

class ReferenceRulesOfAConnectorTest {

	private static final UserPrincipal SENDER = new UserPrincipal("user-1", TenantId.of("tenant-a"), "session-1",
			Set.of());

	private static final List<InvokerItem> ITEMS = List.of(new InvokerItem("url", ItemAccess.PUBLIC, true, null),
			new InvokerItem("label", ItemAccess.PUBLIC, false, null),
			new InvokerItem("apiKey", ItemAccess.PROTECTED, true, null));

	private static final String TEXT_LIKE_A_REFERENCE = "{#global.host} {#global.desk.$.url} {url} \\{label} {##";

	private static final Map<String, ConnectorGlobalVariable> USABLE = Map.of("deskUrl",
			new ConnectorGlobalVariable.Text("https://desk.example.com", ""), "host",
			new ConnectorGlobalVariable.Text("desk.example.org", ""), "port", new ConnectorGlobalVariable.Text("8443", ""),
			"confusing", new ConnectorGlobalVariable.Text(TEXT_LIKE_A_REFERENCE, ""), "deskApiKey",
			new ConnectorGlobalVariable.Secret(new SecretReference(TenantId.of("tenant-a"), "secret-1"),
					Set.of("https://desk.example.com:443"), ""));

	private final ConnectorGlobalVariables variables = mock(ConnectorGlobalVariables.class);

	private final ConnectorReferences references = new ConnectorReferences(variables);

	@BeforeEach
	void eachNameHasAnAnswer() {
		given(variables.findForSender(eq(SENDER), any())).willAnswer(call -> {
			Map<String, ConnectorGlobalVariable> answers = new HashMap<>();
			call.<Set<String>>getArgument(1)
				.forEach(name -> answers.put(name,
						USABLE.getOrDefault(name, new ConnectorGlobalVariable.NotUsable())));
			return answers;
		});
	}

	@ParameterizedTest
	@CsvSource(delimiter = '|', textBlock = """
			{#global.deskUrl}                                 | https://desk.example.com
			{#global.deskUrl}/api                             | https://desk.example.com/api
			https://{#global.host}:{#global.port}/api         | https://desk.example.org:8443/api
			http://{#global.host}/{#global.host}              | http://desk.example.org/desk.example.org
			{#login.body.$.id}{##global.deskUrl}{#global.host} | {#login.body.$.id}{##global.deskUrl}desk.example.org
			""")
	void fillPutsInEachValueAndKeepsTheTextAroundItWhenAPublicItemHasReferences(String text, String filled) {
		assertThat(publicValuesOf(fill(Map.of("url", text)))).isEqualTo(Map.of("url", filled));
	}

	@Test
	void fillReplacesNothingInAValueWhenTheValueLooksLikeAReferenceOrAPlaceholder() {
		assertThat(publicValuesOf(fill(Map.of("label", "a {#global.confusing} b"))))
			.isEqualTo(Map.of("label", "a " + TEXT_LIKE_A_REFERENCE + " b"));
	}

	/// A protected value is a credential, so only the public values are in the result.
	@Test
	void fillKeepsEachPublicValueWhenNoTextHasAReference() {
		FillResult result = fill(Map.of("url", "{eu:1}/{#login.body.$.id}", "apiKey", "Key-" + UUID.randomUUID()));

		assertThat(publicValuesOf(result)).isEqualTo(Map.of("url", "{eu:1}/{#login.body.$.id}"));
	}

	@Test
	void fillAcceptsTheReferenceAndGivesNoPublicValueOfItsItemWhenAProtectedItemHasOnlyTheReferenceToASecret() {
		FillResult result = fill(Map.of("url", "{#global.deskUrl}", "apiKey", "{#global.deskApiKey}"));

		assertThat(publicValuesOf(result)).isEqualTo(Map.of("url", "https://desk.example.com"));
	}

	@ParameterizedTest(name = "{0} in {2}")
	@CsvSource(delimiter = '|', textBlock = """
			a path                | INVALID_REFERENCE          | url    | {#global.deskUrl.$.host}
			no end                | INVALID_REFERENCE          | url    | {#global.deskUrl
			an empty name         | INVALID_REFERENCE          | url    | {#global.deskUrl}{#global.}
			an unusable name      | GLOBAL_VARIABLE_NOT_USABLE | url    | {#global.unknown}/api
			other capital letters | GLOBAL_VARIABLE_NOT_USABLE | url    | {#global.DeskUrl}
			a secret              | GLOBAL_VARIABLE_NOT_USABLE | url    | {#global.deskApiKey}
			text around a secret  | GLOBAL_VARIABLE_NOT_USABLE | label  | Key {#global.deskApiKey}
			no secret             | GLOBAL_VARIABLE_NOT_USABLE | apiKey | {#global.port}
			text around a secret  | GLOBAL_VARIABLE_NOT_USABLE | apiKey | Bearer {#global.deskApiKey}
			2 references          | GLOBAL_VARIABLE_NOT_USABLE | apiKey | {#global.deskApiKey}{#global.deskApiKey}
			a path                | INVALID_REFERENCE          | apiKey | {#global.deskApiKey.$.key}
			an unusable name      | GLOBAL_VARIABLE_NOT_USABLE | apiKey | {#global.unknown}
			""")
	void fillRefusesTheItemWithOneErrorWhenItsTextBreaksARule(String description, ValueProblem problem, String item,
			String text) {
		Map<String, String> texts = new HashMap<>(Map.of("url", "{#global.deskUrl}", "label", "Desk"));
		texts.put(item, text);

		assertThat(errorsOf(fill(texts))).as(description).containsExactly(new ValueError(item, problem));
	}

	@Test
	void fillNamesEachItemWhenSeveralItemsBreakARule() {
		assertThat(errorsOf(
				fill(Map.of("url", "{#global.unknown}", "label", "{#global.port}", "apiKey", "{#global.port}"))))
			.containsExactlyInAnyOrder(new ValueError("url", ValueProblem.GLOBAL_VARIABLE_NOT_USABLE),
					new ValueError("apiKey", ValueProblem.GLOBAL_VARIABLE_NOT_USABLE));
	}

	@Test
	void fillAccepts100ReferencesAndRefuses101WhenTheReferencesAreInSeveralItems() {
		String fifty = "{#global.host}".repeat(50);

		assertThat(publicValuesOf(fill(Map.of("url", fifty, "label", fifty))).get("label"))
			.isEqualTo("desk.example.org".repeat(50));
		assertThat(errorsOf(fill(Map.of("url", fifty, "label", fifty + "{#global.port}")))).isNotEmpty()
			.isSubsetOf(new ValueError("url", ValueProblem.TOO_MANY_REFERENCES),
					new ValueError("label", ValueProblem.TOO_MANY_REFERENCES));
	}

	@Test
	void fillCountsTheReferenceOfAProtectedItemWhenTheReferencesAreInAPublicItemToo() {
		String ninetyNine = "{#global.port}".repeat(99);

		assertThat(publicValuesOf(fill(Map.of("url", ninetyNine, "apiKey", "{#global.deskApiKey}"))))
			.isEqualTo(Map.of("url", "8443".repeat(99)));
		assertThat(errorsOf(
				fill(Map.of("url", ninetyNine + "{#global.port}", "apiKey", "{#global.deskApiKey}"))))
			.isNotEmpty()
			.isSubsetOf(new ValueError("url", ValueProblem.TOO_MANY_REFERENCES),
					new ValueError("apiKey", ValueProblem.TOO_MANY_REFERENCES));
	}

	@ParameterizedTest
	@CsvSource(delimiter = '|', textBlock = """
			UNCONFIRMED_REFERENCE | {#global.deskUrl}/api
			UNCONFIRMED_REFERENCE | {#global.unknown}
			INVALID_REFERENCE     | {#global.deskUrl.$.host}
			""")
	void fillRefusesTheItemWithoutAQueryForItsNamesWhenItsDefaultValueHasAReference(ValueProblem problem, String text) {
		FillResult result = references.fill(SENDER, ITEMS,
				new TextsAfterRequest(Map.of("url", text, "label", "{#global.host}"), Set.of("url")));

		assertThat(errorsOf(result)).containsExactly(new ValueError("url", problem));
		then(variables).should().findForSender(SENDER, Set.of("host"));
	}

	@Test
	void fillKeepsTheDefaultValueWhenItHasNoReference() {
		FillResult result = references.fill(SENDER, ITEMS,
				new TextsAfterRequest(Map.of("url", "https://desk.example.com"), Set.of("url")));

		assertThat(publicValuesOf(result)).isEqualTo(Map.of("url", "https://desk.example.com"));
	}

	/// The value of a global variable can be private, and a log line can show the text of a record.
	@Test
	void toStringShowsNoValueWhenAResultHasOne() {
		assertThat(new ConnectorGlobalVariable.Text("private-value", "").toString()).doesNotContain("private-value");
		assertThat(fill(Map.of("url", "https://{#global.host}")).toString()).contains("Filled")
			.doesNotContain("desk.example.org");
		assertThat(new TextsAfterRequest(Map.of("apiKey", "private-value"), Set.of()).toString())
			.doesNotContain("private-value");
	}

	private FillResult fill(Map<String, String> texts) {
		return references.fill(SENDER, ITEMS, new TextsAfterRequest(texts, Set.of()));
	}

	private static Map<String, String> publicValuesOf(FillResult result) {
		assertThat(result).isInstanceOf(FillResult.Filled.class);
		return ((FillResult.Filled) result).publicValues();
	}

	private static List<ValueError> errorsOf(FillResult result) {
		assertThat(result).isInstanceOf(FillResult.Refused.class);
		return ((FillResult.Refused) result).errors();
	}

}
