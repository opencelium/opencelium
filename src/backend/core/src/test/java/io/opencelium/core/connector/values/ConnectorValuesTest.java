package io.opencelium.core.connector.values;

import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.core.invoker.items.InvokerItem;
import io.opencelium.core.invoker.items.InvokerParts;
import io.opencelium.core.invoker.items.ItemAccess;
import io.opencelium.execution.testsupport.fixture.HashCodes;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The value rules of a make, against the items of the invoker:
 * <ol>
 * <li>Each name in the values is a public or a protected item of the invoker. A private item gets no value.</li>
 * <li>A value is a text with 1 character or more, and core keeps it as it is, without a change of a placeholder. A
 * protected value is not {@code ****}.</li>
 * <li>A public item without a value gets the default value of the invoker, if the item has one.</li>
 * <li>Each required item has a value after rule 3.</li>
 * <li>The value of a protected item goes to the secret storage.</li>
 * <li>The value of a public item stays with the connector.</li>
 * </ol>
 * A refusal names each item that breaks a rule 1 time, and no other item. The defaults of the items are the defaults
 * that the invoker gives, already without their escapes. The values come as the JSON form gives them: a
 * {@link String} for a JSON text, and each other value, also {@code null}, is no text.
 * <p>
 * The read of a connector shows its stored values against the items that the invoker has now, which come without
 * default values. It shows each stored value of a public or a protected item by item name, with {@code ****} when the
 * secret storage holds the value or when the invoker now marks the item as protected. It leaves out the value of an
 * item that is now private or that the invoker no longer has. It names each required item without a value as
 * missing. An invoker that is gone gives no items, and the read then shows no value and no missing item.
 */
class ConnectorValuesTest {

	private static final InvokerItem URL = new InvokerItem("url", ItemAccess.PUBLIC, true, "https://desk.example.com");

	private static final InvokerItem LABEL = new InvokerItem("label", ItemAccess.PUBLIC, false, "Desk {eu:1}");

	private static final InvokerItem TEAM = new InvokerItem("team", ItemAccess.PUBLIC, false, null);

	private static final InvokerItem VERSION = new InvokerItem("api.version", ItemAccess.PUBLIC, false, "v2");

	private static final InvokerItem API_KEY = new InvokerItem("apiKey", ItemAccess.PROTECTED, true, null);

	private static final InvokerItem SECRET = new InvokerItem("$secret", ItemAccess.PROTECTED, false, null);

	private static final InvokerItem AUTHORIZATION = new InvokerItem("authorization", ItemAccess.PRIVATE, false,
			null);

	/** The items of an invoker with each access, 2 required items and 3 defaults. */
	private static final List<InvokerItem> ITEMS = List.of(URL, API_KEY, LABEL, TEAM, VERSION, SECRET, AUTHORIZATION);

	private static final String MASK = "****";

	/** The items of {@link #ITEMS} as the read of a connector gets them: without the default values. */
	private static final List<InvokerItem> READ_ITEMS = ITEMS.stream().map(ConnectorValuesTest::withoutDefault)
		.toList();

	private static final String STORED_URL = "https://desk.example.org";

	private final ConnectorValues values = new ConnectorValues();

	private final String apiKey = secretValue();

	@Test
	void checkAcceptsEachValueAndPutsEachProtectedValueApartWhenEachValueObeysTheRules() {
		String secret = secretValue();

		ValueCheck check = values.check(ITEMS, Map.of("url", "https://desk.example.org", "team", "blue", "apiKey",
				apiKey, "$secret", secret));

		assertThat(check).isInstanceOfSatisfying(ValueCheck.Accepted.class, accepted -> {
			assertThat(accepted.protectedValues()).as("the protected values")
				.isEqualTo(Map.of("apiKey", apiKey, "$secret", secret));
			assertThat(accepted.publicValues()).as("the public values").isEqualTo(Map.of("url",
					"https://desk.example.org", "team", "blue", "label", "Desk {eu:1}", "api.version", "v2"));
		});
	}

	/** Rule 3: a value replaces the default, and an item without a default and without a value gets no value. */
	@Test
	void checkGivesEachPublicItemWithoutAValueTheDefaultOfTheInvokerWhenTheItemHasOne() {
		ValueCheck check = values.check(ITEMS, Map.of("apiKey", apiKey, "label", "Desk Prod"));

		assertThat(check).isInstanceOfSatisfying(ValueCheck.Accepted.class,
				accepted -> assertThat(accepted.publicValues()).as("the public values").isEqualTo(
						Map.of("url", "https://desk.example.com", "label", "Desk Prod", "api.version", "v2")));
	}

	/** Rule 2: no trim, no change of a placeholder or of a backslash, also in a default. */
	@Test
	void checkKeepsEachValueAsItIsWhenTheValueHasSpacesPlaceholdersAndBackslashes() {
		String publicValue = " {url}/\\{team} \\:x ";
		String protectedValue = " {apiKey} \\{" + apiKey + "} ";

		ValueCheck check = values.check(ITEMS, Map.of("team", publicValue, "apiKey", protectedValue));

		assertThat(check).isInstanceOfSatisfying(ValueCheck.Accepted.class, accepted -> {
			assertThat(accepted.publicValues()).as("the public values").containsEntry("team", publicValue)
				.containsEntry("label", "Desk {eu:1}");
			assertThat(accepted.protectedValues()).as("the protected values")
				.isEqualTo(Map.of("apiKey", protectedValue));
		});
	}

	/** Rules 5 and 6: a protected value is never a public value, and a public value never a protected one. */
	@Test
	void checkPutsNoProtectedValueAmongThePublicValuesWhenTheBodyHasBoth() {
		ValueCheck check = values.check(ITEMS, Map.of("apiKey", apiKey, "team", "blue"));

		assertThat(check).isInstanceOfSatisfying(ValueCheck.Accepted.class, accepted -> {
			assertThat(accepted.publicValues()).as("the public values").doesNotContainKey("apiKey")
				.doesNotContainValue(apiKey);
			assertThat(accepted.protectedValues()).as("the protected values").containsOnlyKeys("apiKey");
		});
	}

	@Test
	void checkRefusesTheNameWhenTheBodyGivesAValueForANameThatIsNoItemOfTheInvoker() {
		ValueCheck check = values.check(ITEMS, Map.of("apiKey", apiKey, "region", "x", "$token.value", "y"));

		assertThat(check).isInstanceOfSatisfying(ValueCheck.Refused.class,
				refused -> assertThat(refused.errors()).as("the errors").containsExactlyInAnyOrder(
						new ValueError("region", ValueProblem.UNKNOWN_ITEM),
						new ValueError("$token.value", ValueProblem.UNKNOWN_ITEM)));
	}

	@Test
	void checkRefusesThePrivateItemWhenTheBodyGivesItAValue() {
		ValueCheck check = values.check(ITEMS, Map.of("apiKey", apiKey, "authorization", "Bearer " + apiKey));

		assertThat(check).isInstanceOfSatisfying(ValueCheck.Refused.class,
				refused -> assertThat(refused.errors()).as("the errors")
					.containsExactly(new ValueError("authorization", ValueProblem.PRIVATE_ITEM)));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "team", "url", "$secret" })
	void checkRefusesTheItemWhenItsValueIsEmpty(String item) {
		ValueCheck check = values.check(ITEMS, Map.of("apiKey", apiKey, item, ""));

		assertThat(check).isInstanceOfSatisfying(ValueCheck.Refused.class,
				refused -> assertThat(refused.errors()).as("the errors")
					.containsExactly(new ValueError(item, ValueProblem.EMPTY_VALUE)));
	}

	/** Rule 2: a number, a boolean, {@code null}, a JSON object or a JSON array is no text. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("valuesThatAreNoText")
	void checkRefusesTheItemWhenItsValueIsNoText(String form, String item, Object value) {
		ValueCheck check = values.check(ITEMS, valuesWith("apiKey", apiKey, item, value));

		assertThat(check).isInstanceOfSatisfying(ValueCheck.Refused.class,
				refused -> assertThat(refused.errors()).as("the errors")
					.containsExactly(new ValueError(item, ValueProblem.NOT_TEXT)));
	}

	static Stream<Arguments> valuesThatAreNoText() {
		return Stream.of(
				arguments("a number for a public item", "team", 42),
				arguments("a boolean for a public item", "team", true),
				arguments("null for a public item", "team", null),
				arguments("a JSON object for a public item", "team", Map.of("name", "blue")),
				arguments("a JSON array for a public item", "team", List.of("blue")),
				arguments("a number for a public item with a default", "api.version", 2),
				arguments("a number for a protected item", "$secret", 7.5));
	}

	/** A value that is no text is a value: the required item gets 1 error, and not also the error of no value. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("requiredValuesThatAreNoText")
	void checkNamesTheRequiredItemOnlyAsNoTextWhenItsValueIsNoText(String form, String item, Object value) {
		ValueCheck check = values.check(ITEMS, valuesWith("apiKey", apiKey, item, value));

		assertThat(check).isInstanceOfSatisfying(ValueCheck.Refused.class,
				refused -> assertThat(refused.errors()).as("the errors")
					.containsExactly(new ValueError(item, ValueProblem.NOT_TEXT)));
	}

	static Stream<Arguments> requiredValuesThatAreNoText() {
		return Stream.of(
				arguments("a boolean for the protected item without a default", "apiKey", false),
				arguments("null for the protected item without a default", "apiKey", null),
				arguments("a number for the public item with a default", "url", 443));
	}

	/** A value of 1 character is the shortest value. */
	@Test
	void checkAcceptsTheValueWhenItHasOneCharacter() {
		ValueCheck check = values.check(ITEMS, Map.of("apiKey", "k", "team", " "));

		assertThat(check).isInstanceOfSatisfying(ValueCheck.Accepted.class, accepted -> {
			assertThat(accepted.protectedValues()).as("the protected values").isEqualTo(Map.of("apiKey", "k"));
			assertThat(accepted.publicValues()).as("the public values").containsEntry("team", " ");
		});
	}

	@Test
	void checkRefusesTheProtectedItemWhenItsValueIsTheMask() {
		ValueCheck check = values.check(ITEMS, Map.of("apiKey", apiKey, "$secret", MASK));

		assertThat(check).isInstanceOfSatisfying(ValueCheck.Refused.class,
				refused -> assertThat(refused.errors()).as("the errors")
					.containsExactly(new ValueError("$secret", ValueProblem.MASK_VALUE)));
	}

	/** The mask rule is a rule of the protected items only. */
	@Test
	void checkAcceptsTheMaskWhenItIsTheValueOfAPublicItem() {
		ValueCheck check = values.check(ITEMS, Map.of("apiKey", apiKey, "team", MASK));

		assertThat(check).isInstanceOfSatisfying(ValueCheck.Accepted.class,
				accepted -> assertThat(accepted.publicValues()).as("the public values").containsEntry("team", MASK));
	}

	/** Rule 4: a public required item with a default has a value after rule 3; one without a default has none. */
	@Test
	void checkRefusesEachRequiredItemWithoutAValueWhenTheBodyHasNoValueAndTheInvokerNoDefault() {
		InvokerItem region = new InvokerItem("region", ItemAccess.PUBLIC, true, null);
		List<InvokerItem> items = List.of(URL, API_KEY, region, LABEL, SECRET);

		ValueCheck check = values.check(items, Map.of());

		assertThat(check).isInstanceOfSatisfying(ValueCheck.Refused.class,
				refused -> assertThat(refused.errors()).as("the errors").containsExactlyInAnyOrder(
						new ValueError("apiKey", ValueProblem.MISSING_VALUE),
						new ValueError("region", ValueProblem.MISSING_VALUE)));
	}

	@Test
	void checkAcceptsTheValuesWhenEachRequiredItemHasAValueAndNoOptionalItemHasOne() {
		ValueCheck check = values.check(List.of(URL, API_KEY, TEAM, SECRET), Map.of("apiKey", apiKey));

		assertThat(check).isInstanceOfSatisfying(ValueCheck.Accepted.class, accepted -> {
			assertThat(accepted.publicValues()).as("the public values")
				.isEqualTo(Map.of("url", "https://desk.example.com"));
			assertThat(accepted.protectedValues()).as("the protected values").isEqualTo(Map.of("apiKey", apiKey));
		});
	}

	/** A body with an error of each rule gets 1 error for each item, and the valid values get none. */
	@Test
	void checkNamesEachItemThatBreaksARuleOneTimeWhenTheBodyBreaksSeveralRules() {
		ValueCheck check = values.check(ITEMS, Map.of("url", "", "$secret", MASK, "authorization", "x", "token", "y",
				"team", "blue", "api.version", "v3"));

		assertThat(check).isInstanceOfSatisfying(ValueCheck.Refused.class,
				refused -> assertThat(refused.errors()).as("the errors").containsExactlyInAnyOrder(
						new ValueError("url", ValueProblem.EMPTY_VALUE),
						new ValueError("$secret", ValueProblem.MASK_VALUE),
						new ValueError("authorization", ValueProblem.PRIVATE_ITEM),
						new ValueError("token", ValueProblem.UNKNOWN_ITEM),
						new ValueError("apiKey", ValueProblem.MISSING_VALUE)));
	}

	/** A log line can show the text of a result, and a protected value is a credential. */
	@Test
	void checkGivesAResultWhoseTextShowsNoProtectedValueWhenTheBodyHasOne() {
		ValueCheck check = values.check(ITEMS, Map.of("apiKey", apiKey));

		assertThat(check).as("the result").isInstanceOf(ValueCheck.Accepted.class);
		assertThat(check.toString()).as("the text of the result").doesNotContain(apiKey);
	}

	@Test
	void showGivesEachStoredTextAndTheMaskForEachValueInTheSecretStorageWhenTheItemsAreUnchanged() {
		ShownValues shown = values.show(READ_ITEMS, Map.of("url", STORED_URL, "team", "blue", "label", "Desk {eu:1}",
				"api.version", "v2"), Set.of("apiKey", "$secret"));

		assertThat(shown.values()).as("the values").isEqualTo(Map.of("url", STORED_URL, "team", "blue", "label",
				"Desk {eu:1}", "api.version", "v2", "apiKey", MASK, "$secret", MASK));
		assertThat(shown.missing()).as("the missing items").isEmpty();
	}

	/** The connector keeps the text of an item that was public at the make; the invoker now marks it as protected. */
	@Test
	void showGivesTheMaskWhenTheInvokerNowMarksTheItemOfAStoredTextAsProtected() {
		String team = secretValue();
		List<InvokerItem> items = List.of(withoutDefault(URL), withoutDefault(API_KEY),
				new InvokerItem("team", ItemAccess.PROTECTED, false, null));

		ShownValues shown = values.show(items, Map.of("url", STORED_URL, "team", team), Set.of("apiKey"));

		assertThat(shown.values()).as("the values")
			.isEqualTo(Map.of("url", STORED_URL, "team", MASK, "apiKey", MASK));
		assertThat(shown.values().values()).as("the shown texts").doesNotContain(team);
	}

	/** The secret storage holds the value of an item that was protected at the make; the item is now public. */
	@Test
	void showGivesTheMaskWhenTheSecretStorageHoldsTheValueOfAnItemThatIsNowPublic() {
		List<InvokerItem> items = List.of(withoutDefault(URL), withoutDefault(API_KEY),
				new InvokerItem("$secret", ItemAccess.PUBLIC, false, null));

		ShownValues shown = values.show(items, Map.of("url", STORED_URL), Set.of("apiKey", "$secret"));

		assertThat(shown.values()).as("the values")
			.isEqualTo(Map.of("url", STORED_URL, "apiKey", MASK, "$secret", MASK));
	}

	/** A private item gets no value of a connector, so a stored value of an item that is now private is not shown. */
	@Test
	void showLeavesOutEachStoredValueWhenItsItemIsNowPrivate() {
		List<InvokerItem> items = List.of(withoutDefault(URL), withoutDefault(API_KEY),
				new InvokerItem("team", ItemAccess.PRIVATE, false, null),
				new InvokerItem("$secret", ItemAccess.PRIVATE, false, null));

		ShownValues shown = values.show(items, Map.of("url", STORED_URL, "team", "blue"), Set.of("apiKey", "$secret"));

		assertThat(shown.values()).as("the values").isEqualTo(Map.of("url", STORED_URL, "apiKey", MASK));
		assertThat(shown.missing()).as("the missing items").isEmpty();
	}

	@Test
	void showLeavesOutEachStoredValueWhenTheInvokerHasNoItemWithItsName() {
		List<InvokerItem> items = List.of(withoutDefault(URL), withoutDefault(API_KEY));

		ShownValues shown = values.show(items, Map.of("url", STORED_URL, "team", "blue", "api.version", "v2"),
				Set.of("apiKey", "$secret"));

		assertThat(shown.values()).as("the values").isEqualTo(Map.of("url", STORED_URL, "apiKey", MASK));
		assertThat(shown.missing()).as("the missing items").isEmpty();
	}

	/** The invoker now has a required public item and a required protected item, and the connector has no value. */
	@Test
	void showNamesEachRequiredItemWithoutAValueWhenTheInvokerHasNewRequiredItems() {
		List<InvokerItem> items = List.of(withoutDefault(URL), withoutDefault(API_KEY),
				new InvokerItem("region", ItemAccess.PUBLIC, true, null),
				new InvokerItem("vault", ItemAccess.PROTECTED, true, null), withoutDefault(TEAM),
				withoutDefault(AUTHORIZATION));

		ShownValues shown = values.show(items, Map.of("url", STORED_URL), Set.of("apiKey"));

		assertThat(shown.missing()).as("the missing items").containsExactlyInAnyOrder("region", "vault");
		assertThat(shown.values()).as("the values").isEqualTo(Map.of("url", STORED_URL, "apiKey", MASK));
	}

	/** A stored text and a value in the secret storage are each a value, whatever the access of the item is now. */
	@Test
	void showNamesNoRequiredItemWhenItsValueIsAStoredTextOrInTheSecretStorage() {
		List<InvokerItem> items = List.of(new InvokerItem("url", ItemAccess.PROTECTED, true, null),
				new InvokerItem("apiKey", ItemAccess.PUBLIC, true, null));

		ShownValues shown = values.show(items, Map.of("url", STORED_URL), Set.of("apiKey"));

		assertThat(shown.missing()).as("the missing items").isEmpty();
		assertThat(shown.values()).as("the values").isEqualTo(Map.of("url", MASK, "apiKey", MASK));
	}

	/** The optional public and protected items and the private item have no value. */
	@Test
	void showNamesNoOptionalItemAndNoPrivateItemWhenTheyHaveNoValue() {
		ShownValues shown = values.show(READ_ITEMS, Map.of("url", STORED_URL), Set.of("apiKey"));

		assertThat(shown.missing()).as("the missing items").isEmpty();
		assertThat(shown.values()).as("the values").isEqualTo(Map.of("url", STORED_URL, "apiKey", MASK));
	}

	/** An invoker that is gone gives no items; the read is no error. */
	@Test
	void showGivesNoValuesAndNoMissingItemsWhenTheInvokerHasNoItems() {
		ShownValues shown = values.show(List.of(), Map.of("url", STORED_URL, "team", "blue"), Set.of("apiKey"));

		assertThat(shown.values()).as("the values").isEmpty();
		assertThat(shown.missing()).as("the missing items").isEmpty();
	}

	/**
	 * A change with {@code acceptAddresses} sets the accepted addresses from the request URLs of the invoker. The item
	 * {@code tok} is public now, and the secret storage keeps its value, which the request puts into the host. The
	 * secret takes no part in an address, so the URL has none, and the URL without the item keeps its address.
	 */
	@Test
	void changeGivesNoAddressForAUrlWhenAnItemThatIsPublicNowHasItsValueInTheSecretStorageAndIsInTheHost() {
		InvokerParts invoker = new InvokerParts(List.of(new InvokerItem("tok", ItemAccess.PUBLIC, false, null)),
				List.of("https://api.example.net{tok}/users", "https://api.example.com/status"));

		ValueChange change = change(invoker, new StoredValues(Map.of(), Set.of("tok")), List.of(), Map.of(), true);

		assertThat(change).isInstanceOfSatisfying(ValueChange.Accepted.class,
				accepted -> assertThat(accepted.addresses()).as("the accepted addresses")
					.containsExactly("https://api.example.com:443"));
	}

	/** The new text of the body replaces the secret, so the item is a public value, and it is part of the address. */
	@Test
	void changeGivesTheAddressWithTheNewTextWhenABodyTextReplacesTheSecretOfAnItemThatIsPublicNow() {
		InvokerParts invoker = new InvokerParts(List.of(new InvokerItem("tok", ItemAccess.PUBLIC, false, null)),
				List.of("https://api.example.net{tok}/users"));

		ValueChange change = change(invoker, new StoredValues(Map.of(), Set.of("tok")), List.of(),
				Map.of("tok", ":8443"), true);

		assertThat(change).isInstanceOfSatisfying(ValueChange.Accepted.class,
				accepted -> assertThat(accepted.addresses()).as("the accepted addresses")
					.containsExactly("https://api.example.net:8443"));
	}

	/** Without {@code acceptAddresses} the change keeps the stored addresses, whatever the invoker gives now. */
	@Test
	void changeKeepsTheStoredAddressesWhenTheChangeDoesNotAcceptTheAddresses() {
		InvokerParts invoker = new InvokerParts(List.of(new InvokerItem("tok", ItemAccess.PUBLIC, false, null)),
				List.of("https://api.example.net/users"));

		ValueChange change = change(invoker, new StoredValues(Map.of(), Set.of()), List.of("https://old:443"),
				Map.of("tok", "x"), false);

		assertThat(change).isInstanceOfSatisfying(ValueChange.Accepted.class,
				accepted -> assertThat(accepted.addresses()).as("the accepted addresses")
					.containsExactly("https://old:443"));
	}

	@Test
	void acceptanceAtTheMakeGivesEachAddressOnceInTheOrderOfItsFirstUrlWhenSeveralUrlsHaveTheSameAddress() {
		InvokerParts invoker = new InvokerParts(List.of(),
				List.of("https://b.example.com/tickets", "ftp://files.example.com/reports",
						"https://a.example.com/users", "HTTPS://B.example.com:443/status"));

		Acceptance acceptance = values.acceptanceAtTheMake(invoker, new AddressTexts(Map.of(), Map.of()));

		assertThat(acceptance.addresses()).containsExactly("https://b.example.com:443", "https://a.example.com:443");
	}

	/** An OpenCelium user chooses the hosts of an invoker. */
	@Test
	void changeEndsInAShortTimeWhenManyAddressesHaveOneHashCode() {
		List<String> urls = HashCodes.hostsWithOneHashCode(131_072).map(host -> "https://" + host + ".example.com").toList();
		List<String> stored = urls.stream().map(url -> url + ":443").toList();

		ValueChange change = assertTimeoutPreemptively(Duration.ofSeconds(5),
				() -> change(new InvokerParts(List.of(), urls), new StoredValues(Map.of(), Set.of()), stored, Map.of(), true));

		assertThat(change).isInstanceOfSatisfying(ValueChange.Accepted.class,
				accepted -> assertThat(accepted.addresses()).as("the accepted addresses").isEqualTo(stored));
	}

	private ValueChange change(InvokerParts invoker, StoredValues stored, List<String> addresses, Map<String, ?> body,
			boolean acceptAddresses) {
		Map<String, String> texts = values.textsAfterChange(invoker.items(), stored, body).texts();
		return values.change(invoker, stored, addresses, body, true, false, acceptAddresses,
				new AddressTexts(texts, texts));
	}

	/** The item as the read of a connector gets it: the name, the access and the required flag, no default value. */
	private static InvokerItem withoutDefault(InvokerItem item) {
		return new InvokerItem(item.name(), item.access(), item.required(), null);
	}

	/** 2 values by item name; the second value replaces the first when the 2 item names are equal. */
	private static Map<String, Object> valuesWith(String firstItem, Object first, String secondItem, Object second) {
		Map<String, Object> body = new HashMap<>();
		body.put(firstItem, first);
		body.put(secondItem, second);
		return body;
	}

	/** A value that occurs in no other place; letters, digits and hyphens only. */
	private static String secretValue() {
		return "Key-" + UUID.randomUUID();
	}

}
