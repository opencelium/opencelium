package io.opencelium.core.connector.values;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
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

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The rule of a kept credential. A kept credential is a value in the secret storage of a public or a protected item,
 * or a stored text of an item that the invoker marks as protected now. The public values are the stored texts of the
 * items that are public now, without the kept credentials. A change by an OpenCelium user who is not the owner, for
 * example the tenant admin, must give each kept credential again, as a text or as {@code null}, when it changes a
 * value or turns the TLS certificate check off. Core compares the public values exactly, and a default value that the
 * change takes from the invoker also counts. Core reads no secret, so each other value of the body, a text or
 * {@code null} of an item that is protected now or of a kept credential, counts as a change without a comparison. The
 * rule names each kept credential that the body does not give again, in the order of the invoker. The owner gives no
 * kept credential again.
 * <p>
 * A stored value of an item that the invoker no longer has, or that is private now, is no kept credential: the body
 * cannot name it.
 * <p>
 * A change whose body gives each kept credential again ends the move mark of a connector that moved to a new owner. A
 * body that leaves out 1 kept credential does not end it, also when the change changes no value. Each body gives each
 * kept credential of a connector that has none.
 */
class KeptCredentialTest {

	private static final InvokerItem URL = new InvokerItem("url", ItemAccess.PUBLIC, true, "https://desk.example.com");

	private static final InvokerItem API_KEY = new InvokerItem("apiKey", ItemAccess.PROTECTED, true, null);

	private static final InvokerItem LABEL = new InvokerItem("label", ItemAccess.PUBLIC, false, "Desk {eu:1}");

	private static final InvokerItem TEAM = new InvokerItem("team", ItemAccess.PUBLIC, false, null);

	private static final InvokerItem VERSION = new InvokerItem("api.version", ItemAccess.PUBLIC, false, "v2");

	private static final InvokerItem SECRET = new InvokerItem("$secret", ItemAccess.PROTECTED, false, null);

	private static final InvokerItem AUTHORIZATION = new InvokerItem("authorization", ItemAccess.PRIVATE, false,
			null);

	/** The items of an invoker with each access: {@code apiKey} comes before {@code $secret}. */
	private static final List<InvokerItem> ITEMS = List.of(URL, API_KEY, LABEL, TEAM, VERSION, SECRET, AUTHORIZATION);

	/** The stored texts of a connector of {@link #ITEMS}: each public item has a text other than its default. */
	private static final Map<String, String> TEXTS = Map.of("url", "https://desk.example.org", "label", "Desk Prod",
			"team", "blue", "api.version", "v3");

	/** The 2 protected values in the secret storage, in the order opposite to the order of the invoker. */
	private static final StoredValues STORED = new StoredValues(TEXTS,
			new LinkedHashSet<>(List.of("$secret", "apiKey")));

	private static final List<ValueError> BOTH_KEPT_CREDENTIALS = List.of(
			new ValueError("apiKey", ValueProblem.KEPT_CREDENTIAL),
			new ValueError("$secret", ValueProblem.KEPT_CREDENTIAL));

	private static final boolean OWNER = true;

	private static final boolean NOT_OWNER = false;

	private static final boolean TLS_TURNED_OFF = true;

	private static final boolean TLS_UNCHANGED = false;

	@Test
	void missingNamesEachKeptCredentialInTheOrderOfTheInvokerWhenTheTenantAdminChangesAPublicValueWithoutThem() {
		List<ValueError> missing = KeptCredential.missing(ITEMS, STORED, body("team", "red"),
				with(TEXTS, "team", "red"), NOT_OWNER, TLS_UNCHANGED);

		assertThat(missing).as("the kept credentials that the body does not give").isEqualTo(BOTH_KEPT_CREDENTIALS);
	}

	@Test
	void missingNamesOnlyTheKeptCredentialThatTheBodyDoesNotGiveWhenTheBodyGivesTheOther() {
		List<ValueError> missing = KeptCredential.missing(ITEMS, STORED, body("team", "red", "apiKey", secretValue()),
				with(TEXTS, "team", "red"), NOT_OWNER, TLS_UNCHANGED);

		assertThat(missing).as("the kept credentials that the body does not give")
			.containsExactly(new ValueError("$secret", ValueProblem.KEPT_CREDENTIAL));
	}

	@Test
	void missingIsEmptyWhenTheBodyGivesEachKeptCredentialAsATextOrAsNull() {
		List<ValueError> missing = KeptCredential.missing(ITEMS, STORED,
				body("team", "red", "apiKey", secretValue(), "$secret", null), with(TEXTS, "team", "red"), NOT_OWNER,
				TLS_UNCHANGED);

		assertThat(missing).as("the kept credentials that the body does not give").isEmpty();
	}

	/** An empty body, or a public text that the body gives again as it is, changes no value. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("bodiesThatChangeNoValue")
	void missingIsEmptyWhenTheBodyChangesNoValue(String form, Map<String, Object> body) {
		List<ValueError> missing = KeptCredential.missing(ITEMS, STORED, body, TEXTS, NOT_OWNER, TLS_UNCHANGED);

		assertThat(missing).as("the kept credentials that the body does not give").isEmpty();
	}

	static Stream<Arguments> bodiesThatChangeNoValue() {
		return Stream.of(arguments("an empty body", body()), arguments("the same text", body("team", "blue")));
	}

	/** Core reads no secret, so a new text of a kept credential is a change, and the public values stay the same. */
	@Test
	void missingNamesTheOtherKeptCredentialWhenTheTenantAdminGivesOnlyANewTextOfARequiredProtectedItem() {
		List<ValueError> missing = KeptCredential.missing(ITEMS, STORED, body("apiKey", secretValue()), TEXTS,
				NOT_OWNER, TLS_UNCHANGED);

		assertThat(missing).as("the kept credentials that the body does not give")
			.containsExactly(new ValueError("$secret", ValueProblem.KEPT_CREDENTIAL));
	}

	@Test
	void missingNamesTheOtherKeptCredentialWhenTheTenantAdminGivesOnlyANewTextOfAnOptionalProtectedItem() {
		List<ValueError> missing = KeptCredential.missing(ITEMS, STORED, body("$secret", secretValue()), TEXTS,
				NOT_OWNER, TLS_UNCHANGED);

		assertThat(missing).as("the kept credentials that the body does not give")
			.containsExactly(new ValueError("apiKey", ValueProblem.KEPT_CREDENTIAL));
	}

	/** The removal of a kept credential is a change too. */
	@Test
	void missingNamesTheOtherKeptCredentialWhenTheTenantAdminGivesOnlyNullForAProtectedItem() {
		List<ValueError> missing = KeptCredential.missing(ITEMS, STORED, body("$secret", null), TEXTS, NOT_OWNER,
				TLS_UNCHANGED);

		assertThat(missing).as("the kept credentials that the body does not give")
			.containsExactly(new ValueError("apiKey", ValueProblem.KEPT_CREDENTIAL));
	}

	/**
	 * The connector has no value of {@code $secret}, so {@code $secret} is no kept credential. Its new text is a change
	 * all the same: core does not compare a protected value.
	 */
	@Test
	void missingNamesEachKeptCredentialWhenTheTenantAdminGivesATextForAProtectedItemWithoutAStoredValue() {
		StoredValues stored = new StoredValues(TEXTS, Set.of("apiKey"));

		List<ValueError> missing = KeptCredential.missing(ITEMS, stored, body("$secret", secretValue()), TEXTS,
				NOT_OWNER, TLS_UNCHANGED);

		assertThat(missing).as("the kept credentials that the body does not give")
			.containsExactly(new ValueError("apiKey", ValueProblem.KEPT_CREDENTIAL));
	}

	/** A change of the values by another OpenCelium user stays possible: the body gives each kept credential. */
	@Test
	void missingIsEmptyWhenTheTenantAdminGivesOnlyEachKeptCredentialAsATextOrAsNull() {
		List<ValueError> missing = KeptCredential.missing(ITEMS, STORED, body("apiKey", secretValue(), "$secret", null),
				TEXTS, NOT_OWNER, TLS_UNCHANGED);

		assertThat(missing).as("the kept credentials that the body does not give").isEmpty();
	}

	/** The item {@code team} has no default, so the change removes its public value. */
	@Test
	void missingNamesEachKeptCredentialWhenTheBodyRemovesAPublicValueWithoutADefault() {
		Map<String, String> publicAfter = new LinkedHashMap<>(TEXTS);
		publicAfter.remove("team");

		List<ValueError> missing = KeptCredential.missing(ITEMS, STORED, body("team", null), publicAfter, NOT_OWNER,
				TLS_UNCHANGED);

		assertThat(missing).as("the kept credentials that the body does not give").isEqualTo(BOTH_KEPT_CREDENTIALS);
	}

	@ParameterizedTest(name = "team \"{0}\"")
	@ValueSource(strings = { "Blue", "BLUE", "blue ", " blue" })
	void missingNamesEachKeptCredentialWhenAPublicTextDiffersOnlyInTheCaseOrInASpace(String team) {
		List<ValueError> missing = KeptCredential.missing(ITEMS, STORED, body("team", team), with(TEXTS, "team", team),
				NOT_OWNER, TLS_UNCHANGED);

		assertThat(missing).as("the kept credentials that the body does not give").isEqualTo(BOTH_KEPT_CREDENTIALS);
	}

	@Test
	void missingNamesEachKeptCredentialWhenTheBodyGivesNullForAPublicItemAndTheChangeTakesTheDefaultOfTheInvoker() {
		List<ValueError> missing = KeptCredential.missing(ITEMS, STORED, body("label", null),
				with(TEXTS, "label", "Desk {eu:1}"), NOT_OWNER, TLS_UNCHANGED);

		assertThat(missing).as("the kept credentials that the body does not give").isEqualTo(BOTH_KEPT_CREDENTIALS);
	}

	/** The connector has no value of {@code label}, for example after an invoker change, and the change gives it one. */
	@Test
	void missingNamesEachKeptCredentialWhenAPublicItemWithoutAStoredValueTakesTheDefaultOfTheInvoker() {
		Map<String, String> texts = new LinkedHashMap<>(TEXTS);
		texts.remove("label");
		StoredValues stored = new StoredValues(texts, Set.of("apiKey", "$secret"));

		List<ValueError> missing = KeptCredential.missing(ITEMS, stored, body(), with(TEXTS, "label", "Desk {eu:1}"),
				NOT_OWNER, TLS_UNCHANGED);

		assertThat(missing).as("the kept credentials that the body does not give").isEqualTo(BOTH_KEPT_CREDENTIALS);
	}

	@Test
	void missingIsEmptyWhenTheDefaultThatTheChangeTakesIsTheStoredText() {
		StoredValues stored = new StoredValues(with(TEXTS, "label", "Desk {eu:1}"), Set.of("apiKey", "$secret"));

		List<ValueError> missing = KeptCredential.missing(ITEMS, stored, body("label", null),
				with(TEXTS, "label", "Desk {eu:1}"), NOT_OWNER, TLS_UNCHANGED);

		assertThat(missing).as("the kept credentials that the body does not give").isEmpty();
	}

	@Test
	void missingNamesEachKeptCredentialWhenTheChangeTurnsTheTlsCertificateCheckOffAndChangesNoPublicValue() {
		List<ValueError> missing = KeptCredential.missing(ITEMS, STORED, body(), TEXTS, NOT_OWNER, TLS_TURNED_OFF);

		assertThat(missing).as("the kept credentials that the body does not give").isEqualTo(BOTH_KEPT_CREDENTIALS);
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("changesThatNeedTheKeptCredentials")
	void missingIsEmptyWhenTheOwnerSendsTheChange(String form, Map<String, Object> body,
			Map<String, String> publicAfter, boolean tlsTurnedOff) {
		List<ValueError> missing = KeptCredential.missing(ITEMS, STORED, body, publicAfter, OWNER, tlsTurnedOff);

		assertThat(missing).as("the kept credentials that the body does not give").isEmpty();
	}

	static Stream<Arguments> changesThatNeedTheKeptCredentials() {
		return Stream.of(
				arguments("a new public text", body("team", "red"), with(TEXTS, "team", "red"), TLS_UNCHANGED),
				arguments("a default of the invoker", body("label", null), with(TEXTS, "label", "Desk {eu:1}"),
						TLS_UNCHANGED),
				arguments("the TLS certificate check off", body(), TEXTS, TLS_TURNED_OFF),
				arguments("1 protected value only", body("apiKey", secretValue()), TEXTS, TLS_UNCHANGED),
				arguments("a public text, a default and the TLS check off", body("team", "red", "label", null),
						with(with(TEXTS, "team", "red"), "label", "Desk {eu:1}"), TLS_TURNED_OFF));
	}

	/**
	 * The item {@code team} was public, and the invoker protects it now. Its stored text is a kept credential, and no
	 * public value.
	 */
	@Test
	void missingNamesTheStoredTextOfAnItemThatIsProtectedNowAsAKeptCredential() {
		List<InvokerItem> items = List.of(URL, API_KEY, LABEL, protectedNow(TEAM), VERSION, SECRET, AUTHORIZATION);
		StoredValues stored = new StoredValues(TEXTS, Set.of("apiKey"));
		Map<String, String> publicAfter = Map.of("url", "https://desk.example.net", "label", "Desk Prod",
				"api.version", "v3");

		List<ValueError> missing = KeptCredential.missing(items, stored, body("url", "https://desk.example.net"),
				publicAfter, NOT_OWNER, TLS_UNCHANGED);

		assertThat(missing).as("the kept credentials that the body does not give").containsExactly(
				new ValueError("apiKey", ValueProblem.KEPT_CREDENTIAL),
				new ValueError("team", ValueProblem.KEPT_CREDENTIAL));
	}

	/** The stored text of {@code team} moves into the secret storage, and the public values stay the same. */
	@Test
	void missingIsEmptyWhenTheOnlyStoredTextThatIsNoPublicValueNowIsTheTextOfAnItemThatIsProtectedNow() {
		List<InvokerItem> items = List.of(URL, API_KEY, LABEL, protectedNow(TEAM), VERSION, SECRET, AUTHORIZATION);
		StoredValues stored = new StoredValues(TEXTS, Set.of("apiKey"));
		Map<String, String> publicAfter = Map.of("url", "https://desk.example.org", "label", "Desk Prod",
				"api.version", "v3");

		List<ValueError> missing = KeptCredential.missing(items, stored, body(), publicAfter, NOT_OWNER,
				TLS_UNCHANGED);

		assertThat(missing).as("the kept credentials that the body does not give").isEmpty();
	}

	/** The reference is no secret, but a sender who sees it in a read can have no access to its global variable. */
	@Test
	void changeNeedsTheReferenceOfAProtectedItemAgainWhenAnotherUserChangesAPublicValue() {
		assertThat(changeByAnotherUser(body("team", "red"))).as("the change without the reference")
			.isEqualTo(new ValueChange.Refused(List.of(new ValueError("apiKey", ValueProblem.KEPT_CREDENTIAL))));
		assertThatNoTextIsASecret(changeByAnotherUser(body("team", "red", "apiKey", "{#global.deskApiKey}")));
	}

	@Test
	void changeKeepsTheReferenceOfAProtectedItemAsATextWhenAnotherUserChangesNoValue() {
		assertThatNoTextIsASecret(changeByAnotherUser(body()));
	}

	/**
	 * The item {@code $secret} was protected, and the invoker marks it as public now. Its value in the secret storage is
	 * a kept credential, and no public value.
	 */
	@Test
	void missingNamesTheSecretOfAnItemThatIsPublicNowAsAKeptCredential() {
		List<InvokerItem> items = List.of(URL, API_KEY, LABEL, TEAM, VERSION, publicNow(SECRET), AUTHORIZATION);

		List<ValueError> missing = KeptCredential.missing(items, STORED, body("team", "red"),
				with(TEXTS, "team", "red"), NOT_OWNER, TLS_UNCHANGED);

		assertThat(missing).as("the kept credentials that the body does not give").isEqualTo(BOTH_KEPT_CREDENTIALS);
	}

	@Test
	void missingIsEmptyWhenTheChangeKeepsTheSecretOfAnItemThatIsPublicNowAndChangesNoPublicValue() {
		List<InvokerItem> items = List.of(URL, API_KEY, LABEL, TEAM, VERSION, publicNow(SECRET), AUTHORIZATION);

		List<ValueError> missing = KeptCredential.missing(items, STORED, body(), TEXTS, NOT_OWNER, TLS_UNCHANGED);

		assertThat(missing).as("the kept credentials that the body does not give").isEmpty();
	}

	/**
	 * The item {@code $secret} is public now and has no default, so {@code null} gives it no public value, and the
	 * public values stay the same. Its value in the secret storage is a kept credential, so its removal is a change.
	 */
	@Test
	void missingNamesTheOtherKeptCredentialWhenTheBodyGivesOnlyNullForAnItemThatIsPublicNowAndHasASecret() {
		List<InvokerItem> items = List.of(URL, API_KEY, LABEL, TEAM, VERSION, publicNow(SECRET), AUTHORIZATION);

		List<ValueError> missing = KeptCredential.missing(items, STORED, body("$secret", null), TEXTS, NOT_OWNER,
				TLS_UNCHANGED);

		assertThat(missing).as("the kept credentials that the body does not give")
			.containsExactly(new ValueError("apiKey", ValueProblem.KEPT_CREDENTIAL));
	}

	/** The new text of {@code $secret} is a new public value, and the body gives that kept credential. */
	@Test
	void missingNamesTheOtherKeptCredentialWhenTheBodyGivesATextForAnItemThatIsPublicNowAndHasASecret() {
		List<InvokerItem> items = List.of(URL, API_KEY, LABEL, TEAM, VERSION, publicNow(SECRET), AUTHORIZATION);

		List<ValueError> missing = KeptCredential.missing(items, STORED, body("$secret", "plain"),
				with(TEXTS, "$secret", "plain"), NOT_OWNER, TLS_UNCHANGED);

		assertThat(missing).as("the kept credentials that the body does not give")
			.containsExactly(new ValueError("apiKey", ValueProblem.KEPT_CREDENTIAL));
	}

	/** The invoker has no item {@code oldToken} now, and it marks {@code $secret} as private. */
	@Test
	void missingDoesNotNameASecretOfAnItemThatTheInvokerNoLongerHasOrThatIsPrivateNow() {
		List<InvokerItem> items = List.of(URL, API_KEY, LABEL, TEAM, VERSION, privateNow(SECRET), AUTHORIZATION);
		StoredValues stored = new StoredValues(TEXTS, Set.of("apiKey", "$secret", "oldToken"));

		List<ValueError> missing = KeptCredential.missing(items, stored, body("team", "red", "apiKey", secretValue()),
				with(TEXTS, "team", "red"), NOT_OWNER, TLS_TURNED_OFF);

		assertThat(missing).as("the kept credentials that the body does not give").isEmpty();
	}

	@Test
	void missingIsEmptyWhenTheConnectorHasNoKeptCredential() {
		List<InvokerItem> items = List.of(URL, TEAM);
		StoredValues stored = new StoredValues(Map.of("url", "https://desk.example.org", "team", "blue"), Set.of());

		List<ValueError> missing = KeptCredential.missing(items, stored, body("team", "red"),
				Map.of("url", "https://desk.example.org", "team", "red"), NOT_OWNER, TLS_TURNED_OFF);

		assertThat(missing).as("the kept credentials that the body does not give").isEmpty();
	}

	@Test
	void givesEachKeptCredentialIsTrueWhenTheBodyGivesEachOneAsATextOrAsNull() {
		boolean given = KeptCredential.givesEachKeptCredential(ITEMS, STORED,
				body("team", "red", "apiKey", secretValue(), "$secret", null));

		assertThat(given).as("the body gives each kept credential").isTrue();
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("bodiesThatLeaveOutAKeptCredential")
	void givesEachKeptCredentialIsFalseWhenTheBodyLeavesOutAKeptCredential(String form, List<InvokerItem> items,
			Map<String, Object> body) {
		boolean given = KeptCredential.givesEachKeptCredential(items, STORED, body);

		assertThat(given).as("the body gives each kept credential").isFalse();
	}

	/**
	 * With {@link #ITEMS}, the kept credentials are {@code apiKey} and {@code $secret}. The last 2 bodies leave out only
	 * the item that the invoker changed: the stored text of {@code team}, which was public and is protected now, and the
	 * secret of {@code $secret}, which was protected and is public now.
	 */
	static Stream<Arguments> bodiesThatLeaveOutAKeptCredential() {
		return Stream.of(arguments("an empty body", ITEMS, body()),
				arguments("a public value as it is stored", ITEMS, body("team", "blue")),
				arguments("a new public value", ITEMS, body("team", "red")),
				arguments("only a text for the required kept credential", ITEMS, body("apiKey", secretValue())),
				arguments("only null for the optional kept credential", ITEMS, body("$secret", null)),
				arguments("no value for the stored text of an item that is protected now",
						List.of(URL, API_KEY, LABEL, protectedNow(TEAM), VERSION, SECRET, AUTHORIZATION),
						body("apiKey", secretValue(), "$secret", secretValue())),
				arguments("no value for the secret of an item that is public now",
						List.of(URL, API_KEY, LABEL, TEAM, VERSION, publicNow(SECRET), AUTHORIZATION),
						body("team", "red", "apiKey", secretValue())));
	}

	/** The invoker has no item {@code oldToken} now, and it marks {@code $secret} as private. */
	@Test
	void givesEachKeptCredentialIsTrueWhenTheOtherSecretsAreOfItemsThatTheInvokerNoLongerHasOrThatArePrivateNow() {
		List<InvokerItem> items = List.of(URL, API_KEY, LABEL, TEAM, VERSION, privateNow(SECRET), AUTHORIZATION);
		StoredValues stored = new StoredValues(TEXTS, Set.of("apiKey", "$secret", "oldToken"));

		boolean given = KeptCredential.givesEachKeptCredential(items, stored, body("apiKey", secretValue()));

		assertThat(given).as("the body gives each kept credential").isTrue();
	}

	/** The body gives the first protected value of the connector. */
	@Test
	void givesEachKeptCredentialIsTrueWhenTheConnectorHasNoKeptCredential() {
		StoredValues stored = new StoredValues(TEXTS, Set.of());

		boolean given = KeptCredential.givesEachKeptCredential(ITEMS, stored, body("apiKey", secretValue()));

		assertThat(given).as("the body gives each kept credential").isTrue();
	}

	private static void assertThatNoTextIsASecret(ValueChange change) {
		assertThat(change).isInstanceOfSatisfying(ValueChange.Accepted.class, accepted -> {
			assertThat(accepted.newSecrets()).as("the new secrets").isEmpty();
			assertThat(accepted.keptSecrets()).as("the kept secrets").isEmpty();
		});
	}

	/** The connector has the text of a reference in {@code apiKey}, and no value in the secret storage. */
	private static ValueChange changeByAnotherUser(Map<String, Object> body) {
		StoredValues stored = new StoredValues(with(TEXTS, "apiKey", "{#global.deskApiKey}"), Set.of());
		List<String> addresses = List.of("https://desk.example.org:443");
		Map<String, String> texts = Map.of("url", "https://desk.example.org");

		return new ConnectorValues().change(new InvokerParts(ITEMS, List.of("{url}/status")), stored, addresses, body,
				NOT_OWNER, false, false, new AddressTexts(texts, texts));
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
