package io.opencelium.core.settings;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.opencelium.common.secret.SecretReference;
import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.settings.SettingList.ItemField;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

/**
 * A setting with a list of items: the form of a change, the mask of a read, the secret that an item keeps, and the
 * secrets to delete after an update. The list of the cases is a list of accounts at remote systems: each item has an
 * ID, a name, the address of the remote system, a password for it, and an option that is off by default. The
 * database keeps the password of an item as a secret reference with the owner and the secret ID.
 * <p>
 * A field of an item can hold a list of texts, with bounds for each text and for the number of texts. The ID field
 * and the secret field are not lists. A list of texts can be the address of the secret: an item without a secret
 * keeps the stored secret only when the stored item has each text of its address, compared exactly. An item that
 * removes a text or gives the texts in another order keeps the secret; an item with a new text must give the secret
 * again.
 * <p>
 * A field can have an example, which the template of the list shows to a client that makes a new item. The example is
 * a valid value of the field: the JSON form of its type, inside its bounds, and for a list of texts a number of texts
 * inside their bounds. A secret field has no example, and each field can be without one.
 * <p>
 * The secret of an item can need another field of the item, for example a password that belongs to a username. Only a
 * list with a secret field has the rule, and the field is a field of the list other than the ID field and the secret
 * field. A field that an item can leave out has no default and is neither a list nor a secret.
 * <p>
 * A field of an item can hold a list of sub-items: each sub-item is a JSON object with exactly the text fields that
 * the field names, each text inside its bounds and without a control character, and the number of sub-items is inside
 * its bounds. A sub-item has no ID, no secret, no default and no list. Such a field can be optional: an item without it
 * has no value for it. It is neither the ID field nor the address field of a list. The cases with sub-items are the
 * accounts with an optional list of 1 to 3 forwards, each a pair of a source and a target of 1 to 20 characters.
 */
class SettingListTest {

	private static final SettingList ACCOUNTS = new SettingList(List.of(
			new ItemField("id", SettingType.TEXT, null, 1, 20), new ItemField("name", SettingType.TEXT, null, 1, 50),
			new ItemField("address", SettingType.TEXT, null, 1, 200),
			new ItemField("password", SettingType.SECRET, null, 1, 100),
			new ItemField("active", SettingType.BOOLEAN, false, 0, 0)), "id", "password", "address");

	private static final String ADDRESS_A = "https://a.example.com";

	private static final String ADDRESS_B = "https://b.example.com";

	private static final String ADDRESS_C = "https://c.example.com";

	@Test
	void validateAcceptsTheListWhenEachItemHasEachFieldInItsForm() {
		assertThat(ACCOUNTS
			.validate(List.of(change("a", ADDRESS_A, newPassword()), change("b", ADDRESS_B, newPassword())))).isTrue();
		assertThat(ACCOUNTS.validate(List.of(with(change("a", ADDRESS_A, newPassword()), "active", true)))).isTrue();
	}

	@Test
	void validateAcceptsTheEmptyList() {
		assertThat(ACCOUNTS.validate(List.of())).isTrue();
	}

	@Test
	void validateAcceptsAnItemWhenItHasNoSecret() {
		assertThat(ACCOUNTS.validate(List.of(change("a", ADDRESS_A, null)))).isTrue();
	}

	@Test
	void validateRefusesAnItemWhenItsSecretIsTheMask() {
		assertThat(ACCOUNTS.validate(List.of(change("a", ADDRESS_A, "****")))).isFalse();
	}

	@Test
	void validateRefusesTheListWhenTwoItemsHaveTheSameId() {
		assertThat(ACCOUNTS
			.validate(List.of(change("a", ADDRESS_A, newPassword()), change("a", ADDRESS_B, newPassword())))).isFalse();
	}

	@Test
	void validateRefusesAnItemWhenItHasNoId() {
		Map<String, Object> withoutId = change("a", ADDRESS_A, newPassword());
		withoutId.remove("id");

		assertThat(ACCOUNTS.validate(List.of(withoutId))).isFalse();
	}

	@Test
	void validateRefusesAnItemWhenAFieldWithoutADefaultIsMissing() {
		Map<String, Object> withoutAddress = change("a", ADDRESS_A, newPassword());
		withoutAddress.remove("address");

		assertThat(ACCOUNTS.validate(List.of(withoutAddress))).isFalse();
	}

	@Test
	void validateRefusesAnItemWhenAFieldHasAnotherJsonType() {
		assertThat(ACCOUNTS.validate(List.of(with(change("a", ADDRESS_A, newPassword()), "active", "yes")))).isFalse();
		assertThat(ACCOUNTS.validate(List.of(with(change("a", ADDRESS_A, newPassword()), "name", 5)))).isFalse();
	}

	@Test
	void validateRefusesAnItemWhenAFieldIsOutsideItsBounds() {
		assertThat(ACCOUNTS.validate(List.of(with(change("a", ADDRESS_A, newPassword()), "name", "n".repeat(51)))))
				.isFalse();
		assertThat(ACCOUNTS.validate(List.of(with(change("a", ADDRESS_A, newPassword()), "name", "")))).isFalse();
	}

	@Test
	void validateRefusesAnItemWhenItHasAFieldThatTheListDoesNotName() {
		assertThat(ACCOUNTS.validate(List.of(with(change("a", ADDRESS_A, newPassword()), "port", 443)))).isFalse();
	}

	@Test
	void validateRefusesTheValueWhenItIsNotAListOfObjects() {
		assertThat(ACCOUNTS.validate("a")).isFalse();
		assertThat(ACCOUNTS.validate(change("a", ADDRESS_A, newPassword()))).isFalse();
		assertThat(ACCOUNTS.validate(List.of("a"))).isFalse();
	}

	@Test
	void maskedShowsTheMaskInPlaceOfTheSecretReferenceWhenAnItemHasASecret() {
		List<Map<String, Object>> read = ACCOUNTS
			.masked(List.of(with(stored("a", ADDRESS_A, "secret-of-a"), "active", true)));

		assertThat(read).containsExactly(Map.of("id", "a", "name", "Account a", "address", ADDRESS_A, "password",
				"****", "active", true));
		assertThat(read.toString()).doesNotContain("secret-of-a").doesNotContain("system");
	}

	@Test
	void maskedGivesTheDefaultWhenAStoredItemHasNoValueForAField() {
		List<Map<String, Object>> read = ACCOUNTS.masked(List.of(stored("a", ADDRESS_A, "secret-of-a")));

		assertThat(read).singleElement().satisfies(item -> assertThat(item).containsEntry("active", false));
	}

	@Test
	void maskedKeepsTheOrderOfTheStoredItems() {
		List<Map<String, Object>> read = ACCOUNTS
			.masked(List.of(stored("b", ADDRESS_B, "secret-of-b"), stored("a", ADDRESS_A, "secret-of-a")));

		assertThat(read).extracting(item -> item.get("id")).containsExactly("b", "a");
	}

	@Test
	void keptSecretsKeepsTheStoredSecretWhenTheItemHasNoSecretAndTheSameAddress() {
		var stored = List.of(stored("a", ADDRESS_A, "secret-of-a"));
		var change = List.of(with(change("a", ADDRESS_A, null), "name", "Renamed account"));

		assertThat(ACCOUNTS.keptSecrets(stored, change))
			.contains(Map.of("a", new SecretReference(TenantId.SYSTEM, "secret-of-a")));
	}

	@Test
	void keptSecretsIsEmptyWhenTheItemHasNoSecretAndANewAddress() {
		var stored = List.of(stored("a", ADDRESS_A, "secret-of-a"));

		assertThat(ACCOUNTS.keptSecrets(stored, List.of(change("a", ADDRESS_B, null)))).isEmpty();
	}

	@Test
	void keptSecretsIsEmptyWhenANewItemHasNoSecret() {
		var stored = List.of(stored("a", ADDRESS_A, "secret-of-a"));

		assertThat(ACCOUNTS.keptSecrets(stored, List.of(change("a", ADDRESS_A, null), change("b", ADDRESS_B, null))))
			.isEmpty();
	}

	@Test
	void keptSecretsKeepsNoSecretOfAnItemWhenTheItemGivesANewSecret() {
		var stored = List.of(stored("a", ADDRESS_A, "secret-of-a"), stored("b", ADDRESS_B, "secret-of-b"));
		var change = List.of(change("a", "https://a2.example.com", newPassword()), change("b", ADDRESS_B, null));

		assertThat(ACCOUNTS.keptSecrets(stored, change))
			.contains(Map.of("b", new SecretReference(TenantId.SYSTEM, "secret-of-b")));
	}

	@Test
	void removedSecretsGivesTheSecretOfAnItemWhenTheItemIsRemoved() {
		var before = List.of(stored("a", ADDRESS_A, "secret-of-a"), stored("b", ADDRESS_B, "secret-of-b"));
		var after = List.of(stored("a", ADDRESS_A, "secret-of-a"));

		assertThat(ACCOUNTS.removedSecrets(before, after))
			.containsExactly(new SecretReference(TenantId.SYSTEM, "secret-of-b"));
	}

	@Test
	void removedSecretsGivesTheReplacedSecretWhenAnItemHasANewSecret() {
		var before = List.of(stored("a", ADDRESS_A, "secret-of-a"));
		var after = List.of(stored("a", ADDRESS_A, "new-secret-of-a"));

		assertThat(ACCOUNTS.removedSecrets(before, after))
			.containsExactly(new SecretReference(TenantId.SYSTEM, "secret-of-a"));
	}

	@Test
	void removedSecretsGivesEachSecretWhenTheListIsReset() {
		var before = List.of(stored("a", ADDRESS_A, "secret-of-a"), stored("b", ADDRESS_B, "secret-of-b"));

		assertThat(ACCOUNTS.removedSecrets(before, List.of())).containsExactlyInAnyOrder(
				new SecretReference(TenantId.SYSTEM, "secret-of-a"),
				new SecretReference(TenantId.SYSTEM, "secret-of-b"));
	}

	@Test
	void removedSecretsIsEmptyWhenEachItemKeepsItsSecret() {
		var before = List.of(stored("a", ADDRESS_A, "secret-of-a"));
		var after = List.of(with(stored("a", ADDRESS_A, "secret-of-a"), "name", "Renamed account"));

		assertThat(ACCOUNTS.removedSecrets(before, after)).isEmpty();
	}

	@Test
	void validateAcceptsAListOfTextsWhenTheNumberOfTextsAndEachTextAreInsideTheBounds() {
		SettingList accounts = mirroredAccounts();

		assertThat(accounts.validate(List.of(mirroredChange("a", List.of(ADDRESS_A), newPassword())))).isTrue();
		assertThat(accounts
			.validate(List.of(mirroredChange("a", List.of(ADDRESS_A, ADDRESS_B, ADDRESS_C), newPassword())))).isTrue();
		assertThat(accounts.validate(List.of(mirroredChange("a", List.of("h", "h".repeat(40)), newPassword()))))
			.isTrue();
	}

	@Test
	void validateRefusesAListOfTextsWhenTheNumberOfTextsIsOutsideTheBounds() {
		SettingList accounts = mirroredAccounts();

		assertThat(accounts.validate(List.of(mirroredChange("a", List.of(), newPassword())))).isFalse();
		assertThat(accounts.validate(List.of(mirroredChange("a",
				List.of(ADDRESS_A, ADDRESS_B, ADDRESS_C, "https://d.example.com"), newPassword()))))
			.isFalse();
	}

	@Test
	void validateRefusesAListOfTextsWhenATextIsOutsideItsBounds() {
		SettingList accounts = mirroredAccounts();

		assertThat(accounts.validate(List.of(mirroredChange("a", List.of(ADDRESS_A, ""), newPassword())))).isFalse();
		assertThat(accounts.validate(List.of(mirroredChange("a", List.of(ADDRESS_A, "h".repeat(41)), newPassword()))))
			.isFalse();
	}

	@Test
	void validateRefusesAListOfTextsWhenATextHasAControlCharacter() {
		SettingList accounts = mirroredAccounts();

		assertThat(accounts.validate(List.of(mirroredChange("a", List.of(ADDRESS_A + "\n"), newPassword()))))
			.isFalse();
		assertThat(accounts.validate(List.of(mirroredChange("a", List.of(ADDRESS_A + "\u0000"), newPassword()))))
			.isFalse();
	}

	@Test
	void validateRefusesAListOfTextsWhenAnElementIsNotAText() {
		SettingList accounts = mirroredAccounts();

		assertThat(accounts.validate(List.of(mirroredChange("a", List.of(ADDRESS_A, 5), newPassword())))).isFalse();
		assertThat(accounts.validate(List.of(mirroredChange("a", Arrays.asList(ADDRESS_A, null), newPassword()))))
			.isFalse();
		assertThat(accounts.validate(List.of(mirroredChange("a", List.of(List.of(ADDRESS_A)), newPassword()))))
			.isFalse();
	}

	@Test
	void validateRefusesAListOfTextsWhenTheValueIsOneText() {
		Map<String, Object> change = mirroredChange("a", List.of(ADDRESS_A), newPassword());
		change.put("addresses", ADDRESS_A);

		assertThat(mirroredAccounts().validate(List.of(change))).isFalse();
	}

	@Test
	void validateRefusesAnItemWhenItHasNoListOfTexts() {
		Map<String, Object> change = mirroredChange("a", List.of(ADDRESS_A), newPassword());
		change.remove("addresses");

		assertThat(mirroredAccounts().validate(List.of(change))).isFalse();
	}

	@Test
	void constructorThrowsIllegalArgumentExceptionWhenTheIdFieldIsAListOfTexts() {
		List<ItemField> fields = List.of(ItemField.textList("id", 1, 20, 1, 3),
				new ItemField("name", SettingType.TEXT, null, 1, 50));

		assertThatExceptionOfType(IllegalArgumentException.class)
			.isThrownBy(() -> new SettingList(fields, "id", null, null));
	}

	@Test
	void constructorThrowsIllegalArgumentExceptionWhenTheSecretFieldIsAListOfTexts() {
		List<ItemField> fields = List.of(new ItemField("id", SettingType.TEXT, null, 1, 20),
				new ItemField("address", SettingType.TEXT, null, 1, 200), ItemField.textList("password", 1, 100, 1, 3));

		assertThatExceptionOfType(IllegalArgumentException.class)
			.isThrownBy(() -> new SettingList(fields, "id", "password", "address"));
	}

	@Test
	void maskedShowsEachTextOfAListOfTextsInTheStoredOrder() {
		List<Map<String, Object>> read = mirroredAccounts()
			.masked(List.of(mirroredStored("a", List.of(ADDRESS_B, ADDRESS_A), "secret-of-a")));

		assertThat(read).containsExactly(
				Map.of("id", "a", "addresses", List.of(ADDRESS_B, ADDRESS_A), "password", "****", "active", false));
		assertThat(read.toString()).doesNotContain("secret-of-a");
	}

	@Test
	void keptSecretsKeepsTheStoredSecretWhenTheItemHasNoSecretAndTheSameTextsInTheAddress() {
		var stored = List.of(mirroredStored("a", List.of(ADDRESS_A, ADDRESS_B), "secret-of-a"));
		var change = List.of(with(mirroredChange("a", List.of(ADDRESS_A, ADDRESS_B), null), "active", true));

		assertThat(mirroredAccounts().keptSecrets(stored, change))
			.contains(Map.of("a", new SecretReference(TenantId.SYSTEM, "secret-of-a")));
	}

	@Test
	void keptSecretsKeepsTheStoredSecretWhenTheItemHasNoSecretAndRemovesATextOfTheAddress() {
		var stored = List.of(mirroredStored("a", List.of(ADDRESS_A, ADDRESS_B), "secret-of-a"));
		var change = List.of(mirroredChange("a", List.of(ADDRESS_B), null));

		assertThat(mirroredAccounts().keptSecrets(stored, change))
			.contains(Map.of("a", new SecretReference(TenantId.SYSTEM, "secret-of-a")));
	}

	@Test
	void keptSecretsKeepsTheStoredSecretWhenTheItemHasNoSecretAndTheTextsOfTheAddressInAnotherOrder() {
		var stored = List.of(mirroredStored("a", List.of(ADDRESS_A, ADDRESS_B, ADDRESS_C), "secret-of-a"));
		var change = List.of(mirroredChange("a", List.of(ADDRESS_C, ADDRESS_A, ADDRESS_B), null));

		assertThat(mirroredAccounts().keptSecrets(stored, change))
			.contains(Map.of("a", new SecretReference(TenantId.SYSTEM, "secret-of-a")));
	}

	@Test
	void keptSecretsIsEmptyWhenTheItemHasNoSecretAndANewTextInTheAddress() {
		SettingList accounts = mirroredAccounts();
		var stored = List.of(mirroredStored("a", List.of(ADDRESS_A, ADDRESS_B), "secret-of-a"));

		assertThat(accounts.keptSecrets(stored, List.of(mirroredChange("a", List.of(ADDRESS_A, ADDRESS_B, ADDRESS_C),
				null))))
			.as("an added text")
			.isEmpty();
		assertThat(accounts.keptSecrets(stored, List.of(mirroredChange("a", List.of(ADDRESS_A, ADDRESS_C), null))))
			.as("a replaced text")
			.isEmpty();
	}

	@Test
	void keptSecretsIsEmptyWhenATextOfTheAddressDiffersFromTheStoredTextOnlyInTheCaseOfALetter() {
		var stored = List.of(mirroredStored("a", List.of(ADDRESS_A, ADDRESS_B), "secret-of-a"));
		var change = List.of(mirroredChange("a", List.of("https://A.example.com", ADDRESS_B), null));

		assertThat(mirroredAccounts().keptSecrets(stored, change)).isEmpty();
	}

	@Test
	void keptSecretsKeepsNoSecretWhenTheItemGivesANewSecretWithANewTextInTheAddress() {
		var stored = List.of(mirroredStored("a", List.of(ADDRESS_A, ADDRESS_B), "secret-of-a"));
		var change = List.of(mirroredChange("a", List.of(ADDRESS_A, ADDRESS_B, ADDRESS_C), newPassword()));

		assertThat(mirroredAccounts().keptSecrets(stored, change)).contains(Map.of());
	}

	@Test
	void withExampleKeepsTheExampleWhenItIsAValidText() {
		ItemField name = new ItemField("name", SettingType.TEXT, null, 1, 50);

		assertThat(name.withExample("Account a"))
			.isEqualTo(new ItemField("name", SettingType.TEXT, null, 1, 50, null, "Account a"));
	}

	@Test
	void withExampleKeepsTheExampleWhenItIsAnIntegerInsideTheBounds() {
		ItemField timeout = new ItemField("timeout", SettingType.INTEGER, 5, 1, 30);

		assertThat(timeout.withExample(1)).isEqualTo(new ItemField("timeout", SettingType.INTEGER, 5, 1, 30, null, 1));
		assertThat(timeout.withExample(30))
			.isEqualTo(new ItemField("timeout", SettingType.INTEGER, 5, 1, 30, null, 30));
	}

	@Test
	void withExampleKeepsTheExampleWhenItIsABoolean() {
		ItemField active = new ItemField("active", SettingType.BOOLEAN, false, 0, 0);

		assertThat(active.withExample(true))
			.isEqualTo(new ItemField("active", SettingType.BOOLEAN, false, 0, 0, null, true));
	}

	@Test
	void withExampleKeepsTheExampleWhenItIsAListOfTextsInsideTheBounds() {
		ItemField addresses = ItemField.textList("addresses", 1, 40, 1, 3);

		assertThat(addresses.withExample(List.of(ADDRESS_A, ADDRESS_B))).isEqualTo(new ItemField("addresses",
				SettingType.TEXT, null, 1, 40, new SettingList.TextCount(1, 3), List.of(ADDRESS_A, ADDRESS_B)));
	}

	@Test
	void withExampleGivesTheFieldWithoutAnExampleWhenTheExampleIsNull() {
		for (ItemField field : List.of(new ItemField("name", SettingType.TEXT, null, 1, 50),
				new ItemField("timeout", SettingType.INTEGER, 5, 1, 30),
				new ItemField("active", SettingType.BOOLEAN, false, 0, 0),
				ItemField.textList("addresses", 1, 40, 1, 3),
				new ItemField("password", SettingType.SECRET, null, 1, 100))) {
			assertThat(field.withExample(null)).as("the field %s", field.name()).isEqualTo(field);
		}
	}

	@Test
	void withExampleThrowsIllegalArgumentExceptionWhenTheExampleIsOutsideTheBounds() {
		ItemField name = new ItemField("name", SettingType.TEXT, null, 1, 50);
		ItemField timeout = new ItemField("timeout", SettingType.INTEGER, 5, 1, 30);

		assertThatExceptionOfType(IllegalArgumentException.class).as("a text that is too long")
			.isThrownBy(() -> name.withExample("n".repeat(51)));
		assertThatExceptionOfType(IllegalArgumentException.class).as("an empty text")
			.isThrownBy(() -> name.withExample(""));
		assertThatExceptionOfType(IllegalArgumentException.class).as("an integer below the bounds")
			.isThrownBy(() -> timeout.withExample(0));
		assertThatExceptionOfType(IllegalArgumentException.class).as("an integer above the bounds")
			.isThrownBy(() -> timeout.withExample(31));
	}

	@Test
	void withExampleThrowsIllegalArgumentExceptionWhenTheTextHasAControlCharacter() {
		ItemField name = new ItemField("name", SettingType.TEXT, null, 1, 50);

		assertThatExceptionOfType(IllegalArgumentException.class).isThrownBy(() -> name.withExample("Account\na"));
	}

	@Test
	void withExampleThrowsIllegalArgumentExceptionWhenTheExampleHasAnotherJsonType() {
		ItemField name = new ItemField("name", SettingType.TEXT, null, 1, 50);
		ItemField timeout = new ItemField("timeout", SettingType.INTEGER, 5, 1, 30);
		ItemField active = new ItemField("active", SettingType.BOOLEAN, false, 0, 0);
		ItemField addresses = ItemField.textList("addresses", 1, 40, 1, 3);

		assertThatExceptionOfType(IllegalArgumentException.class).as("a number for a text")
			.isThrownBy(() -> name.withExample(5));
		assertThatExceptionOfType(IllegalArgumentException.class).as("a text for an integer")
			.isThrownBy(() -> timeout.withExample("5"));
		assertThatExceptionOfType(IllegalArgumentException.class).as("a number with a fraction for an integer")
			.isThrownBy(() -> timeout.withExample(5.5));
		assertThatExceptionOfType(IllegalArgumentException.class).as("a text for a boolean")
			.isThrownBy(() -> active.withExample("true"));
		assertThatExceptionOfType(IllegalArgumentException.class).as("1 text for a list of texts")
			.isThrownBy(() -> addresses.withExample(ADDRESS_A));
		assertThatExceptionOfType(IllegalArgumentException.class).as("a number in a list of texts")
			.isThrownBy(() -> addresses.withExample(List.of(ADDRESS_A, 5)));
	}

	@Test
	void withExampleThrowsIllegalArgumentExceptionWhenTheListOfTextsIsOutsideTheBounds() {
		ItemField addresses = ItemField.textList("addresses", 1, 40, 1, 3);

		assertThatExceptionOfType(IllegalArgumentException.class).as("no text")
			.isThrownBy(() -> addresses.withExample(List.of()));
		assertThatExceptionOfType(IllegalArgumentException.class).as("more texts than the bounds")
			.isThrownBy(() -> addresses
				.withExample(List.of(ADDRESS_A, ADDRESS_B, ADDRESS_C, "https://d.example.com")));
		assertThatExceptionOfType(IllegalArgumentException.class).as("a text that is too long")
			.isThrownBy(() -> addresses.withExample(List.of(ADDRESS_A, "h".repeat(41))));
	}

	@Test
	void withExampleThrowsIllegalArgumentExceptionWhenTheFieldIsASecretField() {
		ItemField password = new ItemField("password", SettingType.SECRET, null, 1, 100);

		assertThatExceptionOfType(IllegalArgumentException.class).isThrownBy(() -> password.withExample(newPassword()));
	}

	@Test
	void constructorThrowsIllegalArgumentExceptionWhenASecretFieldHasADefault() {
		String secret = newPassword();

		assertThatExceptionOfType(IllegalArgumentException.class)
			.isThrownBy(() -> new ItemField("password", SettingType.SECRET, secret, 1, 100))
			.withMessageNotContaining(secret);
	}

	@Test
	void constructorThrowsIllegalArgumentExceptionWhenTheExampleIsNotAValidValueOfTheField() {
		assertThatExceptionOfType(IllegalArgumentException.class).as("an integer above the bounds")
			.isThrownBy(() -> new ItemField("timeout", SettingType.INTEGER, 5, 1, 30, null, 31));
		assertThatExceptionOfType(IllegalArgumentException.class).as("an example for a secret field")
			.isThrownBy(() -> new ItemField("password", SettingType.SECRET, null, 1, 100, null, newPassword()));
	}

	@Test
	void maskedGivesTheDefaultListOfTextsWhenAStoredItemHasNoValueForTheField() {
		SettingList list = new SettingList(List.of(new ItemField("id", SettingType.TEXT, null, 1, 20),
				new ItemField("hosts", SettingType.TEXT, List.of(), 1, 40, new SettingList.TextCount(0, 3), null)),
				"id", null, null);

		assertThat(list.validate(List.of(Map.of("id", "a")))).as("an item without the field").isTrue();
		assertThat(list.masked(List.of(Map.of("id", "a")))).singleElement()
			.satisfies(item -> assertThat(item).containsEntry("hosts", List.of()));
	}

	@Test
	void constructorThrowsIllegalArgumentExceptionWhenTheDefaultOfAListOfTextsIsNotValid() {
		SettingList.TextCount upToTwo = new SettingList.TextCount(0, 2);

		assertThatExceptionOfType(IllegalArgumentException.class).as("too many texts")
			.isThrownBy(() -> new ItemField("hosts", SettingType.TEXT, List.of("a", "b", "c"), 1, 40, upToTwo, null));
		assertThatExceptionOfType(IllegalArgumentException.class).as("1 text, not a list")
			.isThrownBy(() -> new ItemField("hosts", SettingType.TEXT, "a", 1, 40, upToTwo, null));
	}

	@Test
	void withSecretNeedingGivesAListWithTheSameFieldsWhenTheNameIsAnotherFieldOfTheList() {
		SettingList withTheRule = ACCOUNTS.withSecretNeeding("name");

		assertThat(withTheRule.fields()).isEqualTo(ACCOUNTS.fields());
		assertThat(withTheRule.idField()).isEqualTo("id");
		assertThat(withTheRule.secretField()).isEqualTo("password");
		assertThat(withTheRule.addressField()).isEqualTo("address");
	}

	@Test
	void withSecretNeedingThrowsIllegalArgumentExceptionWhenTheListHasNoSecretField() {
		SettingList withoutSecret = new SettingList(List.of(new ItemField("id", SettingType.TEXT, null, 1, 20),
				new ItemField("name", SettingType.TEXT, null, 1, 50)), "id", null, null);

		assertThatExceptionOfType(IllegalArgumentException.class)
			.isThrownBy(() -> withoutSecret.withSecretNeeding("name"));
	}

	@Test
	void withSecretNeedingThrowsIllegalArgumentExceptionWhenTheNameIsNotAFieldOfTheList() {
		assertThatExceptionOfType(IllegalArgumentException.class)
			.isThrownBy(() -> ACCOUNTS.withSecretNeeding("username"));
	}

	@Test
	void withSecretNeedingThrowsIllegalArgumentExceptionWhenTheNameIsTheIdFieldOrTheSecretField() {
		assertThatExceptionOfType(IllegalArgumentException.class).as("the ID field")
			.isThrownBy(() -> ACCOUNTS.withSecretNeeding("id"));
		assertThatExceptionOfType(IllegalArgumentException.class).as("the secret field")
			.isThrownBy(() -> ACCOUNTS.withSecretNeeding("password"));
	}

	@Test
	void optionalThrowsIllegalArgumentExceptionWhenTheTypeIsAListOrASecret() {
		assertThatExceptionOfType(IllegalArgumentException.class).as("a list")
			.isThrownBy(() -> ItemField.optional("names", SettingType.LIST, 0, 5));
		assertThatExceptionOfType(IllegalArgumentException.class).as("a secret")
			.isThrownBy(() -> ItemField.optional("password", SettingType.SECRET, 1, 100));
	}

	@Test
	void validateAcceptsAListOfSubItemsWhenEachSubItemHasEachTextFieldInsideTheBounds() {
		SettingList accounts = forwardedAccounts();

		assertThat(accounts.validate(List.of(forwardedChange("a", List.of(forward("in", "out")))))).isTrue();
		assertThat(accounts.validate(List.of(forwardedChange("a",
				List.of(forward("s", "t"), forward("s".repeat(20), "t".repeat(20)), forward("in", "out"))))))
			.isTrue();
	}

	@Test
	void validateAcceptsAnItemWithoutTheListOfSubItemsWhenTheFieldIsOptional() {
		Map<String, Object> withoutForwards = forwardedChange("a", List.of(forward("in", "out")));
		withoutForwards.remove("forwards");

		assertThat(forwardedAccounts().validate(List.of(withoutForwards))).isTrue();
	}

	@Test
	void validateRefusesAnItemWithoutTheListOfSubItemsWhenTheFieldIsNotOptional() {
		SettingList accounts = new SettingList(List.of(new ItemField("id", SettingType.TEXT, null, 1, 20),
				ItemField.subItemList("forwards", List.of("source", "target"), 1, 20, 1, 3)), "id", null, null);

		assertThat(accounts.validate(List.of(Map.of("id", "a")))).isFalse();
		assertThat(accounts.validate(List.of(Map.of("id", "a", "forwards", List.of(forward("in", "out"))))))
			.isTrue();
	}

	@Test
	void validateRefusesAListOfSubItemsWhenTheNumberOfSubItemsIsOutsideTheBounds() {
		SettingList accounts = forwardedAccounts();

		assertThat(accounts.validate(List.of(forwardedChange("a", List.of())))).as("no sub-item").isFalse();
		assertThat(accounts.validate(List.of(forwardedChange("a",
				List.of(forward("a", "1"), forward("b", "2"), forward("c", "3"), forward("d", "4"))))))
			.as("4 sub-items")
			.isFalse();
	}

	@Test
	void validateRefusesASubItemWhenATextFieldIsMissing() {
		assertThat(forwardedAccounts().validate(List.of(forwardedChange("a", List.of(Map.of("source", "in"))))))
			.isFalse();
	}

	@Test
	void validateRefusesASubItemWhenItHasAFieldThatTheListDoesNotName() {
		Map<String, Object> withPort = forward("in", "out");
		withPort.put("port", "443");

		assertThat(forwardedAccounts().validate(List.of(forwardedChange("a", List.of(withPort))))).isFalse();
	}

	@Test
	void validateRefusesASubItemWhenATextIsOutsideItsBoundsOrHasAControlCharacter() {
		SettingList accounts = forwardedAccounts();

		assertThat(accounts.validate(List.of(forwardedChange("a", List.of(forward("", "out")))))).as("an empty text")
			.isFalse();
		assertThat(accounts.validate(List.of(forwardedChange("a", List.of(forward("in", "t".repeat(21)))))))
			.as("a text that is too long")
			.isFalse();
		assertThat(accounts.validate(List.of(forwardedChange("a", List.of(forward("in\n", "out"))))))
			.as("a line feed")
			.isFalse();
	}

	@Test
	void validateRefusesASubItemWhenAFieldIsNotAText() {
		SettingList accounts = forwardedAccounts();

		for (Object value : Arrays.asList(5, true, null, List.of("in"), Map.of("source", "in"))) {
			Map<String, Object> subItem = forward("in", "out");
			subItem.put("target", value);

			assertThat(accounts.validate(List.of(forwardedChange("a", List.of(subItem))))).as("the target %s", value)
				.isFalse();
		}
	}

	@Test
	void validateRefusesAListOfSubItemsWhenTheValueIsNotAnArrayOfObjects() {
		SettingList accounts = forwardedAccounts();

		assertThat(accounts.validate(List.of(forwardedChange("a", "in=out")))).as("a text").isFalse();
		assertThat(accounts.validate(List.of(forwardedChange("a", forward("in", "out"))))).as("1 object").isFalse();
		assertThat(accounts.validate(List.of(forwardedChange("a", List.of("in=out"))))).as("an array of texts")
			.isFalse();
	}

	@Test
	void maskedShowsEachSubItemWithItsTextFieldsInTheStoredOrder() {
		List<Map<String, Object>> forwards = List.of(forward("b", "2"), forward("a", "1"));

		List<Map<String, Object>> read = forwardedAccounts().masked(List.of(forwardedChange("a", forwards)));

		assertThat(read).singleElement()
			.satisfies(item -> assertThat(item).containsEntry("forwards", forwards).doesNotContainKey("password"));
	}

	@Test
	void maskedShowsNoFieldWhenAStoredItemHasNoListOfSubItems() {
		Map<String, Object> withoutForwards = forwardedChange("a", List.of());
		withoutForwards.remove("forwards");

		assertThat(forwardedAccounts().masked(List.of(withoutForwards))).singleElement()
			.satisfies(item -> assertThat(item).doesNotContainKey("forwards"));
	}

	@Test
	void withExampleKeepsTheExampleWhenItIsAValidListOfSubItems() {
		ItemField forwards = ItemField.subItemList("forwards", List.of("source", "target"), 1, 20, 1, 3);
		List<Map<String, Object>> example = List.of(forward("in", "out"));

		assertThat(forwards.withExample(example).example()).isEqualTo(example);
	}

	@Test
	void withExampleThrowsIllegalArgumentExceptionWhenTheExampleIsNotAValidListOfSubItems() {
		ItemField forwards = ItemField.subItemList("forwards", List.of("source", "target"), 1, 20, 1, 3);

		assertThatExceptionOfType(IllegalArgumentException.class).as("no sub-item")
			.isThrownBy(() -> forwards.withExample(List.of()));
		assertThatExceptionOfType(IllegalArgumentException.class).as("a sub-item without a text field")
			.isThrownBy(() -> forwards.withExample(List.of(Map.of("source", "in"))));
		assertThatExceptionOfType(IllegalArgumentException.class).as("1 text")
			.isThrownBy(() -> forwards.withExample("in=out"));
	}

	@Test
	void constructorThrowsIllegalArgumentExceptionWhenTheIdFieldOrTheAddressFieldIsAListOfSubItems() {
		ItemField forwards = ItemField.subItemList("forwards", List.of("source", "target"), 1, 20, 1, 3);
		List<ItemField> fields = List.of(new ItemField("id", SettingType.TEXT, null, 1, 20), forwards,
				new ItemField("password", SettingType.SECRET, null, 1, 100));

		assertThatExceptionOfType(IllegalArgumentException.class).as("the ID field")
			.isThrownBy(() -> new SettingList(fields, "forwards", null, null));
		assertThatExceptionOfType(IllegalArgumentException.class).as("the address field")
			.isThrownBy(() -> new SettingList(fields, "id", "password", "forwards"));
	}

	@Test
	void asOptionalThrowsIllegalArgumentExceptionWhenTheFieldHasADefaultOrIsASecret() {
		assertThatExceptionOfType(IllegalArgumentException.class).as("a field with a default")
			.isThrownBy(() -> new ItemField("active", SettingType.BOOLEAN, false, 0, 0).asOptional());
		assertThatExceptionOfType(IllegalArgumentException.class).as("a secret field")
			.isThrownBy(() -> new ItemField("password", SettingType.SECRET, null, 1, 100).asOptional());
	}

	/**
	 * The list of the cases with sub-items: accounts with an ID, a password and an optional list of 1 to 3 forwards.
	 * Each forward has a source and a target, each a text of 1 to 20 characters.
	 */
	private static SettingList forwardedAccounts() {
		return new SettingList(List.of(new ItemField("id", SettingType.TEXT, null, 1, 20),
				new ItemField("address", SettingType.TEXT, null, 1, 200),
				new ItemField("password", SettingType.SECRET, null, 1, 100),
				ItemField.subItemList("forwards", List.of("source", "target"), 1, 20, 1, 3).asOptional()), "id",
				"password", "address");
	}

	/** An item of a change of the forwarded accounts, without a password, with the value of the forwards. */
	private static Map<String, Object> forwardedChange(String id, Object forwards) {
		Map<String, Object> item = new LinkedHashMap<>();
		item.put("id", id);
		item.put("address", ADDRESS_A);
		item.put("forwards", forwards);
		return item;
	}

	/** 1 sub-item of the forwards, as the JSON parser gives it. */
	private static Map<String, Object> forward(String source, String target) {
		Map<String, Object> forward = new LinkedHashMap<>();
		forward.put("source", source);
		forward.put("target", target);
		return forward;
	}

	/**
	 * The list of the cases with a list of texts: accounts at remote systems with 1 to 3 mirrors. Each item has an
	 * ID, the address of each mirror as a text of 1 to 40 characters, a password that each mirror gets, and an option
	 * that is off by default. The addresses are the address of the password.
	 */
	private static SettingList mirroredAccounts() {
		return new SettingList(List.of(new ItemField("id", SettingType.TEXT, null, 1, 20),
				ItemField.textList("addresses", 1, 40, 1, 3),
				new ItemField("password", SettingType.SECRET, null, 1, 100),
				new ItemField("active", SettingType.BOOLEAN, false, 0, 0)), "id", "password", "addresses");
	}

	/** An item of a change of the mirrored accounts; without the password when {@code password} is null. */
	private static Map<String, Object> mirroredChange(String id, List<?> addresses, String password) {
		Map<String, Object> item = new LinkedHashMap<>();
		item.put("id", id);
		item.put("addresses", addresses);
		if (password != null) {
			item.put("password", password);
		}
		return item;
	}

	/** An item of the mirrored accounts as the database keeps it: the password is a secret reference. */
	private static Map<String, Object> mirroredStored(String id, List<String> addresses, String secretId) {
		Map<String, Object> item = new LinkedHashMap<>();
		item.put("id", id);
		item.put("addresses", addresses);
		item.put("password", Map.of("owner", TenantId.SYSTEM.value(), "id", secretId));
		return item;
	}

	/** An item of a change as the JSON parser gives it; without the password when {@code password} is null. */
	private static Map<String, Object> change(String id, String address, String password) {
		Map<String, Object> item = new LinkedHashMap<>();
		item.put("id", id);
		item.put("name", "Account " + id);
		item.put("address", address);
		if (password != null) {
			item.put("password", password);
		}
		return item;
	}

	/** An item as the database keeps it: the password is a secret reference of the installation. */
	private static Map<String, Object> stored(String id, String address, String secretId) {
		Map<String, Object> item = new LinkedHashMap<>();
		item.put("id", id);
		item.put("name", "Account " + id);
		item.put("address", address);
		item.put("password", Map.of("owner", TenantId.SYSTEM.value(), "id", secretId));
		return item;
	}

	/** A new random password, so that no password of the cases is fixed in the code. */
	private static String newPassword() {
		return UUID.randomUUID().toString();
	}

	private static Map<String, Object> with(Map<String, Object> item, String field, Object value) {
		item.put(field, value);
		return item;
	}

}
