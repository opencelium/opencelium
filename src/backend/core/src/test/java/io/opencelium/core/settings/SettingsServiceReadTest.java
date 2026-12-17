package io.opencelium.core.settings;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.bson.Document;
import org.junit.jupiter.api.Test;

import io.opencelium.common.secret.SecretProvider;
import io.opencelium.common.secret.SecretReference;
import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.settings.SettingsService.SettingTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * A feature reads the items of its list setting through the setting reader: each stored item with the secret
 * reference in its secret field, never the mask of the settings API and never a plaintext. An item whose stored
 * secret field is not a valid secret reference has no secret field. The default items apply when the database has no
 * value, and a setting key that is not a list setting has no items.
 * <p>
 * A feature reads the value of its integer setting through the setting reader too: the stored number, or the default
 * when the database has no value. A stored value that is not a number, and an integer setting without a value and
 * without a default, stop the read with an error that names the setting key; a setting key that is not an integer
 * setting has no integer.
 * <p>
 * The templates of the settings API give 1 template for each list setting, in the order of the setting keys: the
 * maximum number of items of the list, and the fields of 1 item of the list in their order, each with its default and
 * its example. A list without a fixed upper bound has no maximum number of items. A setting that is not a list setting
 * has no template.
 */
class SettingsServiceReadTest {

	private static final String KEY = "remote.accounts";

	/** The default item of the list setting of the test: an account without a password. */
	private static final Map<String, Object> DEFAULT_ACCOUNT = Map.of("id", "local", "address",
			"https://local.example.com");

	/**
	 * A list setting of the test: accounts at remote systems, each with the password for its address, and 1 account by
	 * default.
	 */
	private static final SettingDefinition ACCOUNTS = new SettingDefinition(KEY, SettingType.LIST,
			List.of(DEFAULT_ACCOUNT), 0, 10,
			new SettingList(List.of(new SettingList.ItemField("id", SettingType.TEXT, null, 1, 20),
					new SettingList.ItemField("address", SettingType.TEXT, null, 1, 200),
					new SettingList.ItemField("password", SettingType.SECRET, null, 1, 100)), "id", "password",
					"address"),
			null);

	/** An integer setting of the test without a default: the timeout of the remote systems in seconds. */
	private static final SettingDefinition TIMEOUT = new SettingDefinition("remote.timeout", SettingType.INTEGER, null,
			1, 60);

	private final SettingsRepository repository = mock(SettingsRepository.class);

	private final SettingReader settings = new SettingsService(
			new SettingRegistry(List.of(ACCOUNTS, BrokerSettings.PASSWORD, BrokerSettings.PORT, TIMEOUT)), repository,
			mock(TenantSettingsRepository.class), mock(SecretProvider.class));

	@Test
	void itemsGivesTheSecretReferenceInTheSecretFieldWhenTheItemHasAStoredSecret() {
		String secretId = UUID.randomUUID().toString();
		storeItems(new Document("id", "erp").append("address", "https://erp.example.com")
			.append("password", new Document("owner", "system").append("id", secretId)));

		List<Map<String, Object>> items = settings.items(KEY);

		assertThat(items).hasSize(1);
		assertThat(items.getFirst()).containsEntry("id", "erp")
			.containsEntry("address", "https://erp.example.com")
			.containsEntry("password", new SecretReference(TenantId.SYSTEM, secretId));
	}

	@Test
	void itemsGivesNoSecretFieldWhenTheStoredSecretIsNotASecretReference() {
		storeItems(new Document("id", "erp").append("address", "https://erp.example.com").append("password", "****"),
				new Document("id", "crm").append("address", "https://crm.example.com")
					.append("password", new Document("owner", "system")));

		List<Map<String, Object>> items = settings.items(KEY);

		assertThat(items).extracting(item -> item.get("id")).containsExactly("erp", "crm");
		assertThat(items).allSatisfy(item -> assertThat(item).doesNotContainKey("password"));
	}

	@Test
	void itemsGivesTheDefaultItemsWhenTheDatabaseHasNoValue() {
		when(repository.installationValues()).thenReturn(Optional.empty());

		assertThat(settings.items(KEY)).containsExactly(DEFAULT_ACCOUNT);
	}

	@Test
	void itemsThrowsIllegalArgumentExceptionWhenTheSettingIsNotAList() {
		when(repository.installationValues()).thenReturn(Optional.empty());

		assertThatExceptionOfType(IllegalArgumentException.class)
			.isThrownBy(() -> settings.items(BrokerSettings.PASSWORD.key()));
	}

	@Test
	void itemsThrowsIllegalArgumentExceptionWhenNoSettingHasTheKey() {
		when(repository.installationValues()).thenReturn(Optional.empty());

		assertThatExceptionOfType(IllegalArgumentException.class).isThrownBy(() -> settings.items("remote.unknown"));
	}

	@Test
	void templatesGivesOneTemplateForEachListSettingInTheOrderOfTheSettingKeys() {
		SettingDefinition sinks = new SettingDefinition("audit.sinks", SettingType.LIST, List.of(), 0, 5,
				new SettingList(List.of(new SettingList.ItemField("id", SettingType.TEXT, null, 1, 20),
						new SettingList.ItemField("url", SettingType.TEXT, null, 1, 200)), "id", null, null),
				null);

		List<SettingTemplate> templates = serviceOf(ACCOUNTS, BrokerSettings.PORT, sinks).templates();

		assertThat(templates).extracting(SettingTemplate::key).containsExactly("audit.sinks", KEY);
	}

	@Test
	void templatesGivesEachFieldOfTheListWithItsDefaultAndItsExampleInTheOrderOfTheFields() {
		List<SettingList.ItemField> fields = List.of(
				new SettingList.ItemField("id", SettingType.TEXT, null, 1, 20, null, "erp"),
				new SettingList.ItemField("address", SettingType.TEXT, null, 1, 200, null, "https://erp.example.com"),
				new SettingList.ItemField("password", SettingType.SECRET, null, 1, 100, null, null),
				new SettingList.ItemField("active", SettingType.BOOLEAN, false, 0, 0, null, true));
		SettingDefinition accounts = new SettingDefinition(KEY, SettingType.LIST, List.of(), 0, 10,
				new SettingList(fields, "id", "password", "address"), null);

		List<SettingTemplate> templates = serviceOf(accounts, BrokerSettings.PORT).templates();

		assertThat(templates).singleElement().extracting(SettingTemplate::fields).isEqualTo(fields);
	}

	@Test
	void templatesGivesTheUpperBoundOfTheListAsTheMaximumNumberOfItems() {
		assertThat(serviceOf(ACCOUNTS).templates()).singleElement().extracting(SettingTemplate::maxItems).isEqualTo(10);
	}

	@Test
	void templatesGivesNoMaximumNumberOfItemsWhenTheListHasNoFixedUpperBound() {
		SettingDefinition unbounded = new SettingDefinition(KEY, SettingType.LIST, List.of(), 0, Integer.MAX_VALUE,
				ACCOUNTS.list(), null);

		assertThat(serviceOf(unbounded).templates()).singleElement().extracting(SettingTemplate::maxItems).isNull();
	}

	@Test
	void templatesGivesNoTemplateWhenNoSettingIsAListSetting() {
		assertThat(serviceOf(BrokerSettings.PASSWORD, BrokerSettings.PORT, TIMEOUT).templates()).isEmpty();
	}

	@Test
	void integerGivesTheStoredNumberWhenTheDatabaseHasAValue() {
		storePort(5673);

		assertThat(settings.integer(BrokerSettings.PORT.key())).isEqualTo(5673);
	}

	@Test
	void integerGivesTheDefaultWhenTheDatabaseHasNoValue() {
		when(repository.installationValues()).thenReturn(Optional.empty());

		assertThat(settings.integer(BrokerSettings.PORT.key())).isEqualTo(5672);
	}

	@Test
	void integerThrowsIllegalStateExceptionNamingTheKeyWhenTheStoredValueIsNotANumber() {
		storePort("5673");

		assertThatExceptionOfType(IllegalStateException.class)
			.isThrownBy(() -> settings.integer(BrokerSettings.PORT.key()))
			.withMessageContaining(BrokerSettings.PORT.key());
	}

	@Test
	void integerThrowsIllegalStateExceptionNamingTheKeyWhenTheSettingHasNoValueAndNoDefault() {
		when(repository.installationValues()).thenReturn(Optional.empty());

		assertThatExceptionOfType(IllegalStateException.class).isThrownBy(() -> settings.integer(TIMEOUT.key()))
			.withMessageContaining(TIMEOUT.key());
	}

	@Test
	void integerThrowsIllegalArgumentExceptionWhenTheSettingIsNotAnInteger() {
		when(repository.installationValues()).thenReturn(Optional.empty());

		assertThatExceptionOfType(IllegalArgumentException.class)
			.isThrownBy(() -> settings.integer(BrokerSettings.PASSWORD.key()));
	}

	@Test
	void integerThrowsIllegalArgumentExceptionWhenNoSettingHasTheKey() {
		when(repository.installationValues()).thenReturn(Optional.empty());

		assertThatExceptionOfType(IllegalArgumentException.class).isThrownBy(() -> settings.integer("remote.unknown"));
	}

	/** A settings service with only the setting definitions of the case. */
	private SettingsService serviceOf(SettingDefinition... definitions) {
		return new SettingsService(new SettingRegistry(List.of(definitions)), repository,
				mock(TenantSettingsRepository.class), mock(SecretProvider.class));
	}

	/** The installation settings document with the value in the field of the broker port. */
	private void storePort(Object port) {
		when(repository.installationValues())
			.thenReturn(Optional.of(new Document("_id", "installation").append("broker", new Document("port", port))));
	}

	/** The installation settings document with the items in the field of the setting key. */
	private void storeItems(Document... items) {
		when(repository.installationValues()).thenReturn(Optional.of(
				new Document("_id", "installation").append("remote", new Document("accounts", List.of(items)))));
	}

}
