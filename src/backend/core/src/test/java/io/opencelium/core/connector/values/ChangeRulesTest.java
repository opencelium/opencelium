package io.opencelium.core.connector.values;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import io.opencelium.core.invoker.items.InvokerItem;
import io.opencelium.core.invoker.items.ItemAccess;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The rules of a change of the values of a connector, against the items that its invoker has now and the values that
 * core keeps for the connector. The body merges into the stored values: a text replaces the value of its item, a JSON
 * {@code null} removes it, and each item that the body does not name keeps its value. Then the value rules of a make
 * apply to all values: a public item without a value gets the default of the invoker, and each required item has a
 * value.
 * <p>
 * A body entry obeys the rules of a make: its name is a public or a protected item, its value is a text with 1
 * character or more, and the value of a protected item is not {@code ****}. Only a change also refuses {@code ****}
 * for a public item whose value is in the secret storage. A JSON {@code null} is valid for a public or a protected
 * item: it removes the value. The errors name first the entries of the body in the order of the body, then each
 * required item without a value in the order of the invoker.
 * <p>
 * The result puts each value where core keeps it. A value in the secret storage stays there, also when its item is
 * public now. A new text follows the access that its item has now, and the old secret of that item is not kept. The
 * stored text of an item that is protected now moves into the secret storage as a new secret. A stored value of an
 * item that the invoker no longer has, or that is private now, is in no part of the result, and its secret is not
 * kept.
 * <p>
 * The text of a result shows no new secret: a log line can show the text of a record.
 */
class ChangeRulesTest {

	private static final InvokerItem URL = new InvokerItem("url", ItemAccess.PUBLIC, true, "https://desk.example.com");

	private static final InvokerItem API_KEY = new InvokerItem("apiKey", ItemAccess.PROTECTED, true, null);

	private static final InvokerItem LABEL = new InvokerItem("label", ItemAccess.PUBLIC, false, "Desk {eu:1}");

	private static final InvokerItem TEAM = new InvokerItem("team", ItemAccess.PUBLIC, false, null);

	private static final InvokerItem VERSION = new InvokerItem("api.version", ItemAccess.PUBLIC, false, "v2");

	private static final InvokerItem SECRET = new InvokerItem("$secret", ItemAccess.PROTECTED, false, null);

	private static final InvokerItem AUTHORIZATION = new InvokerItem("authorization", ItemAccess.PRIVATE, false,
			null);

	/** A public item without a default value that a connector must have. */
	private static final InvokerItem REGION = new InvokerItem("region", ItemAccess.PUBLIC, true, null);

	/** The items of an invoker with each access, 2 required items and 3 defaults. */
	private static final List<InvokerItem> ITEMS = List.of(URL, API_KEY, LABEL, TEAM, VERSION, SECRET, AUTHORIZATION);

	/** The stored texts of a connector of {@link #ITEMS}: each public item has a text other than its default. */
	private static final Map<String, String> TEXTS = Map.of("url", "https://desk.example.org", "label", "Desk Prod",
			"team", "blue", "api.version", "v3");

	/** The items of {@link #ITEMS} whose values the secret storage holds: each protected item. */
	private static final Set<String> SECRET_ITEMS = Set.of("apiKey", "$secret");

	private static final StoredValues STORED = new StoredValues(TEXTS, SECRET_ITEMS);

	@Test
	void applyReplacesThePublicValueOfTheBodyAndKeepsEachOtherValueWhenTheBodyNamesOnePublicItem() {
		ValueChange change = ChangeRules.apply(ITEMS, STORED, body("team", "red"));

		assertThat(change).isInstanceOfSatisfying(ValueChange.Accepted.class, accepted -> {
			assertThat(accepted.publicValues()).as("the public values").isEqualTo(Map.of("url",
					"https://desk.example.org", "label", "Desk Prod", "team", "red", "api.version", "v3"));
			assertThat(accepted.newSecrets()).as("the new secrets").isEmpty();
			assertThat(accepted.keptSecrets()).as("the kept secrets").isEqualTo(SECRET_ITEMS);
		});
	}

	@Test
	void applyPutsTheNewTextAmongTheNewSecretsAndKeepsNotTheOldSecretWhenTheBodyReplacesAProtectedValue() {
		String apiKey = secretValue();

		ValueChange change = ChangeRules.apply(ITEMS, STORED, body("apiKey", apiKey));

		assertThat(change).isInstanceOfSatisfying(ValueChange.Accepted.class, accepted -> {
			assertThat(accepted.newSecrets()).as("the new secrets").isEqualTo(Map.of("apiKey", apiKey));
			assertThat(accepted.keptSecrets()).as("the kept secrets").isEqualTo(Set.of("$secret"));
			assertThat(accepted.publicValues()).as("the public values").isEqualTo(TEXTS);
		});
	}

	@Test
	void applyKeepsNoValueOfTheItemWhenTheBodyGivesNullForAnOptionalProtectedItem() {
		ValueChange change = ChangeRules.apply(ITEMS, STORED, body("$secret", null));

		assertThat(change).isInstanceOfSatisfying(ValueChange.Accepted.class, accepted -> {
			assertThat(accepted.keptSecrets()).as("the kept secrets").isEqualTo(Set.of("apiKey"));
			assertThat(accepted.newSecrets()).as("the new secrets").isEmpty();
			assertThat(accepted.publicValues()).as("the public values").isEqualTo(TEXTS);
		});
	}

	/** The item {@code url} is required, and its default gives it a value. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("publicItemsWithADefault")
	void applyGivesTheDefaultOfTheInvokerWhenTheBodyGivesNullForAPublicItemWithADefault(String item,
			String defaultValue) {
		ValueChange change = ChangeRules.apply(ITEMS, STORED, body(item, null));

		assertThat(change).isInstanceOfSatisfying(ValueChange.Accepted.class,
				accepted -> assertThat(accepted.publicValues()).as("the public values").isEqualTo(with(TEXTS, item,
						defaultValue)));
	}

	static Stream<Arguments> publicItemsWithADefault() {
		return Stream.of(arguments("label", "Desk {eu:1}"), arguments("api.version", "v2"),
				arguments("url", "https://desk.example.com"));
	}

	@Test
	void applyRemovesThePublicValueWhenTheBodyGivesNullForAnOptionalPublicItemWithoutADefault() {
		ValueChange change = ChangeRules.apply(ITEMS, STORED, body("team", null));

		assertThat(change).isInstanceOfSatisfying(ValueChange.Accepted.class, accepted -> {
			assertThat(accepted.publicValues()).as("the public values").isEqualTo(Map.of("url",
					"https://desk.example.org", "label", "Desk Prod", "api.version", "v3"));
			assertThat(accepted.keptSecrets()).as("the kept secrets").isEqualTo(SECRET_ITEMS);
		});
	}

	@Test
	void applyGivesMissingValueWhenTheBodyGivesNullForTheRequiredProtectedItem() {
		ValueChange change = ChangeRules.apply(ITEMS, STORED, body("apiKey", null));

		assertThat(change).isEqualTo(
				new ValueChange.Refused(List.of(new ValueError("apiKey", ValueProblem.MISSING_VALUE))));
	}

	/** Each other value of the connector obeys the rules, so the entry is the 1 error. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("entryRuleBreaks")
	void applyGivesTheProblemOfTheBodyEntryWhenTheEntryBreaksARule(String form, String item, Object value,
			ValueProblem problem) {
		ValueChange change = ChangeRules.apply(ITEMS, STORED, body(item, value));

		assertThat(change).isEqualTo(new ValueChange.Refused(List.of(new ValueError(item, problem))));
	}

	static Stream<Arguments> entryRuleBreaks() {
		return Stream.of(arguments("a name that is no item", "region", "eu", ValueProblem.UNKNOWN_ITEM),
				arguments("null for a name that is no item", "region", null, ValueProblem.UNKNOWN_ITEM),
				arguments("a text for a private item", "authorization", "Bearer x", ValueProblem.PRIVATE_ITEM),
				arguments("null for a private item", "authorization", null, ValueProblem.PRIVATE_ITEM),
				arguments("a number", "team", 42, ValueProblem.NOT_TEXT),
				arguments("a boolean", "team", true, ValueProblem.NOT_TEXT),
				arguments("a JSON object", "apiKey", Map.of("value", "x"), ValueProblem.NOT_TEXT),
				arguments("a JSON array", "apiKey", List.of("x"), ValueProblem.NOT_TEXT),
				arguments("an empty public value", "team", "", ValueProblem.EMPTY_VALUE),
				arguments("an empty protected value", "apiKey", "", ValueProblem.EMPTY_VALUE),
				arguments("the mask for a required protected item", "apiKey", "****", ValueProblem.MASK_VALUE),
				arguments("the mask for an optional protected item", "$secret", "****", ValueProblem.MASK_VALUE));
	}

	/** The item {@code team} was public, and the invoker protects it now. */
	@Test
	void applyMovesTheStoredTextIntoTheNewSecretsWhenTheItemIsProtectedNowAndTheBodyDoesNotNameIt() {
		List<InvokerItem> items = List.of(URL, API_KEY, LABEL, protectedNow(TEAM), VERSION, SECRET, AUTHORIZATION);

		ValueChange change = ChangeRules.apply(items, STORED, body("url", "https://desk.example.net"));

		assertThat(change).isInstanceOfSatisfying(ValueChange.Accepted.class, accepted -> {
			assertThat(accepted.newSecrets()).as("the new secrets").isEqualTo(Map.of("team", "blue"));
			assertThat(accepted.publicValues()).as("the public values").isEqualTo(Map.of("url",
					"https://desk.example.net", "label", "Desk Prod", "api.version", "v3"));
			assertThat(accepted.keptSecrets()).as("the kept secrets").isEqualTo(SECRET_ITEMS);
		});
	}

	@Test
	void applyPutsTheNewTextAmongTheNewSecretsWhenTheItemIsProtectedNowAndTheBodyGivesATextForIt() {
		List<InvokerItem> items = List.of(URL, API_KEY, LABEL, protectedNow(TEAM), VERSION, SECRET, AUTHORIZATION);

		ValueChange change = ChangeRules.apply(items, STORED, body("team", "red"));

		assertThat(change).isInstanceOfSatisfying(ValueChange.Accepted.class, accepted -> {
			assertThat(accepted.newSecrets()).as("the new secrets").isEqualTo(Map.of("team", "red"));
			assertThat(accepted.publicValues()).as("the public values").doesNotContainKey("team");
		});
	}

	@Test
	void applyKeepsNoValueOfTheItemWhenTheItemIsProtectedNowAndTheBodyGivesNullForIt() {
		List<InvokerItem> items = List.of(URL, API_KEY, LABEL, protectedNow(TEAM), VERSION, SECRET, AUTHORIZATION);

		ValueChange change = ChangeRules.apply(items, STORED, body("team", null));

		assertThat(change).isInstanceOfSatisfying(ValueChange.Accepted.class, accepted -> {
			assertThat(accepted.newSecrets()).as("the new secrets").isEmpty();
			assertThat(accepted.publicValues()).as("the public values").doesNotContainKey("team");
			assertThat(accepted.keptSecrets()).as("the kept secrets").isEqualTo(SECRET_ITEMS);
		});
	}

	/** The item {@code $secret} was protected, and the invoker marks it as public now. */
	@Test
	void applyKeepsTheSecretOfAnItemThatIsPublicNowWhenTheBodyDoesNotNameIt() {
		List<InvokerItem> items = List.of(URL, API_KEY, LABEL, TEAM, VERSION, publicNow(SECRET), AUTHORIZATION);

		ValueChange change = ChangeRules.apply(items, STORED, body("team", "red"));

		assertThat(change).isInstanceOfSatisfying(ValueChange.Accepted.class, accepted -> {
			assertThat(accepted.keptSecrets()).as("the kept secrets").isEqualTo(SECRET_ITEMS);
			assertThat(accepted.publicValues()).as("the public values").doesNotContainKey("$secret");
			assertThat(accepted.newSecrets()).as("the new secrets").isEmpty();
		});
	}

	@Test
	void applyPutsTheNewTextAmongThePublicValuesAndKeepsNotTheSecretWhenTheItemIsPublicNowAndTheBodyGivesATextForIt() {
		List<InvokerItem> items = List.of(URL, API_KEY, LABEL, TEAM, VERSION, publicNow(SECRET), AUTHORIZATION);

		ValueChange change = ChangeRules.apply(items, STORED, body("$secret", "plain"));

		assertThat(change).isInstanceOfSatisfying(ValueChange.Accepted.class, accepted -> {
			assertThat(accepted.publicValues()).as("the public values").isEqualTo(with(TEXTS, "$secret", "plain"));
			assertThat(accepted.keptSecrets()).as("the kept secrets").isEqualTo(Set.of("apiKey"));
			assertThat(accepted.newSecrets()).as("the new secrets").isEmpty();
		});
	}

	/** A read shows the mask for the kept secret, so a client that sends the read back must not replace the secret. */
	@Test
	void applyGivesMaskValueWhenTheItemWithAKeptSecretIsPublicNowAndTheBodyGivesTheMaskForIt() {
		List<InvokerItem> items = List.of(URL, API_KEY, LABEL, TEAM, VERSION, publicNow(SECRET), AUTHORIZATION);

		ValueChange change = ChangeRules.apply(items, STORED, body("$secret", "****"));

		assertThat(change).isEqualTo(
				new ValueChange.Refused(List.of(new ValueError("$secret", ValueProblem.MASK_VALUE))));
	}

	/** A read shows the mask also for a stored text whose item is protected now. */
	@Test
	void applyGivesMaskValueWhenTheItemWithAStoredTextIsProtectedNowAndTheBodyGivesTheMaskForIt() {
		List<InvokerItem> items = List.of(URL, API_KEY, LABEL, protectedNow(TEAM), VERSION, SECRET, AUTHORIZATION);

		ValueChange change = ChangeRules.apply(items, STORED, body("team", "****"));

		assertThat(change).isEqualTo(
				new ValueChange.Refused(List.of(new ValueError("team", ValueProblem.MASK_VALUE))));
	}

	@Test
	void applyTakesTheMaskAsATextWhenTheItemIsPublicAndHasNoKeptSecret() {
		ValueChange change = ChangeRules.apply(ITEMS, STORED, body("team", "****"));

		assertThat(change).isInstanceOfSatisfying(ValueChange.Accepted.class,
				accepted -> assertThat(accepted.publicValues()).as("the public values")
					.isEqualTo(with(TEXTS, "team", "****")));
	}

	/**
	 * The invoker has no item {@code region} and no item {@code oldToken} now, and it marks {@code team} and
	 * {@code $secret} as private.
	 */
	@Test
	void applyDropsEachStoredValueOfAnItemThatTheInvokerNoLongerHasOrThatIsPrivateNow() {
		List<InvokerItem> items = List.of(URL, API_KEY, LABEL, privateNow(TEAM), VERSION, privateNow(SECRET));
		StoredValues stored = new StoredValues(with(TEXTS, "region", "eu"), Set.of("apiKey", "$secret", "oldToken"));

		ValueChange change = ChangeRules.apply(items, stored, body("label", "Desk Test"));

		assertThat(change).isInstanceOfSatisfying(ValueChange.Accepted.class, accepted -> {
			assertThat(accepted.publicValues()).as("the public values").isEqualTo(Map.of("url",
					"https://desk.example.org", "label", "Desk Test", "api.version", "v3"));
			assertThat(accepted.keptSecrets()).as("the kept secrets").isEqualTo(Set.of("apiKey"));
			assertThat(accepted.newSecrets()).as("the new secrets").isEmpty();
		});
	}

	@Test
	void applyKeepsEachValueWhenTheBodyIsEmpty() {
		ValueChange change = ChangeRules.apply(ITEMS, STORED, Map.of());

		assertThat(change).isInstanceOfSatisfying(ValueChange.Accepted.class, accepted -> {
			assertThat(accepted.publicValues()).as("the public values").isEqualTo(TEXTS);
			assertThat(accepted.newSecrets()).as("the new secrets").isEmpty();
			assertThat(accepted.keptSecrets()).as("the kept secrets").isEqualTo(SECRET_ITEMS);
		});
	}

	/** The connector has no value of {@code label} and of {@code api.version}, for example after an invoker change. */
	@Test
	void applyGivesTheDefaultOfTheInvokerWhenAPublicItemHasNoStoredValueAndTheBodyDoesNotNameIt() {
		StoredValues stored = new StoredValues(Map.of("url", "https://desk.example.org"), Set.of("apiKey"));

		ValueChange change = ChangeRules.apply(ITEMS, stored, body("team", "red"));

		assertThat(change).isInstanceOfSatisfying(ValueChange.Accepted.class,
				accepted -> assertThat(accepted.publicValues()).as("the public values").isEqualTo(Map.of("url",
						"https://desk.example.org", "team", "red", "label", "Desk {eu:1}", "api.version", "v2")));
	}

	/** The invoker has a new required item, and the connector has no value of it. */
	@Test
	void applyGivesMissingValueWhenARequiredItemHasNoValueAfterTheChange() {
		List<InvokerItem> items = List.of(URL, API_KEY, LABEL, TEAM, VERSION, SECRET, AUTHORIZATION, REGION);

		ValueChange change = ChangeRules.apply(items, STORED, body("team", "red"));

		assertThat(change).isEqualTo(
				new ValueChange.Refused(List.of(new ValueError("region", ValueProblem.MISSING_VALUE))));
	}

	/**
	 * The order of the body is neither the order of the invoker nor the order of the names. {@code apiKey: null} is a
	 * valid entry, and it leaves the required item without a value.
	 */
	@Test
	void applyGivesTheErrorsOfTheBodyEntriesInTheOrderOfTheBodyAndThenTheMissingItemsInTheOrderOfTheInvoker() {
		List<InvokerItem> items = List.of(URL, API_KEY, TEAM, REGION, AUTHORIZATION);
		StoredValues stored = new StoredValues(Map.of("url", "https://desk.example.org"), Set.of("apiKey"));

		ValueChange change = ChangeRules.apply(items, stored,
				body("team", "", "nope", "x", "apiKey", null, "authorization", "Bearer x"));

		assertThat(change).isInstanceOfSatisfying(ValueChange.Refused.class,
				refused -> assertThat(refused.errors()).as("the errors").containsExactly(
						new ValueError("team", ValueProblem.EMPTY_VALUE),
						new ValueError("nope", ValueProblem.UNKNOWN_ITEM),
						new ValueError("authorization", ValueProblem.PRIVATE_ITEM),
						new ValueError("apiKey", ValueProblem.MISSING_VALUE),
						new ValueError("region", ValueProblem.MISSING_VALUE)));
	}

	/** A log line can show the text of a result, and a new secret is a credential. */
	@Test
	void applyGivesAResultWhoseTextShowsNoNewSecretWhenTheBodyReplacesAProtectedValue() {
		String apiKey = secretValue();

		ValueChange change = ChangeRules.apply(ITEMS, STORED, body("apiKey", apiKey));

		assertThat(change).as("the result").isInstanceOf(ValueChange.Accepted.class);
		assertThat(change.toString()).as("the text of the result").doesNotContain(apiKey);
	}


	/**
	 * @param namesAndValues pairs of an item name and its value as the JSON form gives it; a value can be {@code null}
	 * @return the values of a body in the order of the pairs
	 */
	private static Map<String, Object> body(Object... namesAndValues) {
		Map<String, Object> body = new LinkedHashMap<>();
		for (int i = 0; i < namesAndValues.length; i += 2) {
			body.put((String) namesAndValues[i], namesAndValues[i + 1]);
		}
		return body;
	}

	/** @return the texts with the text of the item; each other text stays */
	private static Map<String, String> with(Map<String, String> texts, String item, String text) {
		Map<String, String> changed = new LinkedHashMap<>(texts);
		changed.put(item, text);
		return changed;
	}

	private static InvokerItem protectedNow(InvokerItem item) {
		return new InvokerItem(item.name(), ItemAccess.PROTECTED, item.required(), null);
	}

	private static InvokerItem publicNow(InvokerItem item) {
		return new InvokerItem(item.name(), ItemAccess.PUBLIC, item.required(), null);
	}

	private static InvokerItem privateNow(InvokerItem item) {
		return new InvokerItem(item.name(), ItemAccess.PRIVATE, false, null);
	}

	/** A value that occurs in no other place; letters, digits and hyphens only. */
	private static String secretValue() {
		return "Key-" + UUID.randomUUID();
	}

}
