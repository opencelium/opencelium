package io.opencelium.core.settings;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.common.secret.SecretProvider;
import io.opencelium.common.secret.SecretReference;
import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.settings.SettingsService.SettingTemplate;
import io.opencelium.core.tenant.CurrentTenant;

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
 * A feature reads a truth value in the same way. It also reads a text, and a text setting without a value and without a
 * default has no text. The text of a tenant setting is that of the current tenant. The read of a text refuses a secret
 * setting, and an error of a stored value that is no text does not show that value. The read of a host follows the same
 * rules for a setting with a host name or an IP address, and it refuses a text setting. Each read goes to the database,
 * so the next read gives a value that another core instance changed. The read of a secret setting gives its secret
 * reference, and nothing without a stored secret.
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

	private static final SettingDefinition HOST = new SettingDefinition("broker.host", SettingType.HOST, null, 1, 253);

	private static final SettingDefinition PORT = new SettingDefinition("broker.port", SettingType.INTEGER, 5672, 1,
			65535);

	private static final SettingDefinition VIRTUAL_HOST = new SettingDefinition("broker.virtual-host", SettingType.TEXT,
			"/", 1, 255);

	private static final SettingDefinition USERNAME = new SettingDefinition("broker.username", SettingType.TEXT, null, 1,
			255);

	private static final SettingDefinition PASSWORD = new SettingDefinition("broker.password", SettingType.SECRET, null,
			1, 255);

	/** An integer setting of the test without a default: the timeout of the remote systems in seconds. */
	private static final SettingDefinition TIMEOUT = new SettingDefinition("remote.timeout", SettingType.INTEGER, null,
			1, 60);

	/** A truth-value setting of the test without a default. */
	private static final SettingDefinition VERIFIED = new SettingDefinition("remote.verified", SettingType.BOOLEAN,
			null, 0, 0);

	/** A tenant setting of the test: a text without a default. */
	private static final SettingDefinition COLOUR = new SettingDefinition("team.colour", SettingType.TEXT, null, 1, 20,
			null, null, SettingOwner.TENANT);

	private final SettingsRepository repository = mock(SettingsRepository.class);

	private final SettingReader settings = new SettingsService(
			new SettingRegistry(List.of(ACCOUNTS, HOST, PASSWORD, PORT, USERNAME, VIRTUAL_HOST, TIMEOUT, VERIFIED)),
			repository, mock(TenantSettingsRepository.class), mock(SecretProvider.class));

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
			.isThrownBy(() -> settings.items(PASSWORD.key()));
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

		List<SettingTemplate> templates = serviceOf(ACCOUNTS, PORT, sinks).templates();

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

		List<SettingTemplate> templates = serviceOf(accounts, PORT).templates();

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
		assertThat(serviceOf(PASSWORD, PORT, TIMEOUT).templates()).isEmpty();
	}

	@Test
	void integerGivesTheStoredNumberWhenTheDatabaseHasAValue() {
		storePort(5673);

		assertThat(settings.integer(PORT.key())).isEqualTo(5673);
	}

	@Test
	void integerGivesTheDefaultWhenTheDatabaseHasNoValue() {
		when(repository.installationValues()).thenReturn(Optional.empty());

		assertThat(settings.integer(PORT.key())).isEqualTo(5672);
	}

	@Test
	void integerThrowsIllegalStateExceptionNamingTheKeyWhenTheStoredValueIsNotANumber() {
		storePort("5673");

		assertThatExceptionOfType(IllegalStateException.class)
			.isThrownBy(() -> settings.integer(PORT.key()))
			.withMessageContaining(PORT.key());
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
			.isThrownBy(() -> settings.integer(PASSWORD.key()));
	}

	@Test
	void integerThrowsIllegalArgumentExceptionWhenNoSettingHasTheKey() {
		when(repository.installationValues()).thenReturn(Optional.empty());

		assertThatExceptionOfType(IllegalArgumentException.class).isThrownBy(() -> settings.integer("remote.unknown"));
	}

	@ParameterizedTest(name = "{1} with the default {0}")
	@CsvSource({ "true, false", "false, true" })
	void truthValueGivesTheStoredValueWhenTheDatabaseHasAValue(boolean defaultValue, boolean stored) {
		storeActive(stored);

		assertThat(serviceOf(active(defaultValue)).truthValue("remote.active")).isEqualTo(stored);
	}

	@ParameterizedTest(name = "the default {0}")
	@ValueSource(booleans = { true, false })
	void truthValueGivesTheDefaultWhenTheDatabaseHasNoValue(boolean defaultValue) {
		when(repository.installationValues()).thenReturn(Optional.empty());

		assertThat(serviceOf(active(defaultValue)).truthValue("remote.active")).isEqualTo(defaultValue);
	}

	@Test
	void truthValueGivesTheNewValueWhenTheDatabaseValueChangesAfterARead() {
		SettingReader reader = serviceOf(active(true));
		storeActive(false);
		boolean before = reader.truthValue("remote.active");

		storeActive(true);

		assertThat(before).as("the read before the change").isFalse();
		assertThat(reader.truthValue("remote.active")).as("the read after the change").isTrue();
	}

	@Test
	void truthValueThrowsIllegalStateExceptionNamingTheKeyWhenTheStoredValueIsNotATruthValue() {
		SettingReader reader = serviceOf(active(true));
		storeActive("true");

		assertThatExceptionOfType(IllegalStateException.class).isThrownBy(() -> reader.truthValue("remote.active"))
			.withMessageContaining("remote.active");
	}

	@Test
	void truthValueThrowsIllegalStateExceptionNamingTheKeyWhenTheSettingHasNoValueAndNoDefault() {
		when(repository.installationValues()).thenReturn(Optional.empty());

		assertThatExceptionOfType(IllegalStateException.class).isThrownBy(() -> settings.truthValue(VERIFIED.key()))
			.withMessageContaining(VERIFIED.key());
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "broker.port", "broker.host", "broker.username", "broker.password", "remote.accounts",
			"remote.unknown" })
	void truthValueThrowsIllegalArgumentExceptionWhenNoSettingWithATruthValueHasTheKey(String key) {
		when(repository.installationValues()).thenReturn(Optional.empty());

		assertThatExceptionOfType(IllegalArgumentException.class).isThrownBy(() -> settings.truthValue(key));
	}

	@Test
	void textGivesTheStoredTextWhenTheDatabaseHasAValue() {
		storeBroker("virtual-host", "/oc");

		assertThat(settings.text(VIRTUAL_HOST.key())).contains("/oc");
	}

	@Test
	void textGivesTheDefaultWhenTheDatabaseHasNoValue() {
		when(repository.installationValues()).thenReturn(Optional.empty());

		assertThat(settings.text(VIRTUAL_HOST.key())).contains("/");
	}

	@Test
	void textGivesNothingWhenTheSettingHasNoValueAndNoDefault() {
		when(repository.installationValues()).thenReturn(Optional.empty());

		assertThat(settings.text(USERNAME.key())).isEmpty();
	}

	@Test
	void textGivesTheNewTextWhenTheDatabaseValueChangesAfterARead() {
		storeBroker("username", "oc");
		Optional<String> before = settings.text(USERNAME.key());

		storeBroker("username", "oc-2");

		assertThat(before).as("the read before the change").contains("oc");
		assertThat(settings.text(USERNAME.key())).as("the read after the change").contains("oc-2");
	}

	/** The database of each tenant has its own text. */
	@Test
	void textGivesTheTextOfTheCurrentTenantWhenTheSettingBelongsToATenant() {
		TenantId acme = TenantId.of("acme");
		TenantId other = TenantId.of("other");
		TenantSettingsRepository tenantRepository = mock(TenantSettingsRepository.class);
		when(tenantRepository.values(acme))
			.thenReturn(Optional.of(new Document("team", new Document("colour", "crimson"))));
		when(tenantRepository.values(other)).thenReturn(Optional.empty());
		CurrentTenant currentTenant = mock(CurrentTenant.class);
		SettingReader reader = new SettingsService(new SettingRegistry(List.of(COLOUR)), repository, tenantRepository,
				mock(SecretProvider.class), currentTenant);

		when(currentTenant.get()).thenReturn(acme);
		Optional<String> ofAcme = reader.text(COLOUR.key());
		when(currentTenant.get()).thenReturn(other);
		Optional<String> ofTheOther = reader.text(COLOUR.key());

		assertThat(ofAcme).as("the text of the tenant with a value").contains("crimson");
		assertThat(ofTheOther).as("the text of the tenant without a value").isEmpty();
	}

	@Test
	void textThrowsIllegalStateExceptionWithTheKeyAndWithoutTheValueWhenTheStoredValueIsNotAText() {
		storeBroker("username", 77_310);

		assertThatExceptionOfType(IllegalStateException.class)
			.isThrownBy(() -> settings.text(USERNAME.key()))
			.withMessageContaining(USERNAME.key())
			.withMessageNotContaining("77310");
	}

	/** The database keeps a secret reference for the secret setting. The error does not show it. */
	@Test
	void textThrowsIllegalArgumentExceptionWithoutTheSecretReferenceWhenTheSettingIsASecret() {
		String secretId = UUID.randomUUID().toString();
		storeBroker("password", new Document("owner", "system").append("id", secretId));

		assertThatExceptionOfType(IllegalArgumentException.class)
			.isThrownBy(() -> settings.text(PASSWORD.key()))
			.withMessageNotContaining(secretId);
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "broker.port", "broker.host", "remote.verified", "remote.accounts", "remote.unknown" })
	void textThrowsIllegalArgumentExceptionWhenNoTextSettingHasTheKey(String key) {
		when(repository.installationValues()).thenReturn(Optional.empty());

		assertThatExceptionOfType(IllegalArgumentException.class).isThrownBy(() -> settings.text(key));
	}

	@Test
	void hostGivesTheStoredHostWhenTheDatabaseHasAValue() {
		storeBroker("host", "rabbit.internal");

		assertThat(settings.host(HOST.key())).contains("rabbit.internal");
	}

	@Test
	void hostGivesNothingWhenTheSettingHasNoValueAndNoDefault() {
		storePort(5673);

		assertThat(settings.host(HOST.key())).isEmpty();
	}

	@Test
	void hostGivesNothingWhenTheDatabaseValueIsRemovedAfterARead() {
		storeBroker("host", "rabbit.internal");
		Optional<String> before = settings.host(HOST.key());

		when(repository.installationValues()).thenReturn(Optional.empty());

		assertThat(before).as("the read before the change").contains("rabbit.internal");
		assertThat(settings.host(HOST.key())).as("the read after the change").isEmpty();
	}

	@Test
	void hostThrowsIllegalStateExceptionWithTheKeyAndWithoutTheValueWhenTheStoredValueIsNotAText() {
		storeBroker("host", 77_310);

		assertThatExceptionOfType(IllegalStateException.class)
			.isThrownBy(() -> settings.host(HOST.key()))
			.withMessageContaining(HOST.key())
			.withMessageNotContaining("77310");
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "broker.port", "broker.username", "broker.password", "remote.verified", "remote.accounts",
			"remote.unknown" })
	void hostThrowsIllegalArgumentExceptionWhenNoHostSettingHasTheKey(String key) {
		when(repository.installationValues()).thenReturn(Optional.empty());

		assertThatExceptionOfType(IllegalArgumentException.class).isThrownBy(() -> settings.host(key));
	}

	@Test
	void secretReferenceGivesTheStoredReferenceWhenTheDatabaseHasAValue() {
		String secretId = UUID.randomUUID().toString();
		storeBroker("password", new Document("owner", "system").append("id", secretId));

		assertThat(settings.secretReference(PASSWORD.key())).contains(new SecretReference(TenantId.SYSTEM, secretId));
	}

	@Test
	void secretReferenceGivesNothingWhenTheSettingHasNoValue() {
		storeBroker("username", "oc");

		assertThat(settings.secretReference(PASSWORD.key())).isEmpty();
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "broker.port", "broker.host", "broker.username", "remote.verified", "remote.accounts",
			"remote.unknown" })
	void secretReferenceThrowsIllegalArgumentExceptionWhenNoSecretSettingHasTheKey(String key) {
		when(repository.installationValues()).thenReturn(Optional.empty());

		assertThatExceptionOfType(IllegalArgumentException.class).isThrownBy(() -> settings.secretReference(key));
	}

	/** A settings service with only the setting definitions of the case. */
	private SettingsService serviceOf(SettingDefinition... definitions) {
		return new SettingsService(new SettingRegistry(List.of(definitions)), repository,
				mock(TenantSettingsRepository.class), mock(SecretProvider.class));
	}

	/** A truth-value setting of the test with a default: an account is active. */
	private static SettingDefinition active(boolean defaultValue) {
		return new SettingDefinition("remote.active", SettingType.BOOLEAN, defaultValue, 0, 0);
	}

	/** The installation settings document with the value in the field of the active accounts. */
	private void storeActive(Object active) {
		when(repository.installationValues()).thenReturn(
				Optional.of(new Document("_id", "installation").append("remote", new Document("active", active))));
	}

	/** The installation settings document with the value in the field of the broker port. */
	private void storePort(Object port) {
		storeBroker("port", port);
	}

	/** The installation settings document with the value in 1 field of the broker. */
	private void storeBroker(String field, Object value) {
		when(repository.installationValues())
			.thenReturn(Optional.of(new Document("_id", "installation").append("broker", new Document(field, value))));
	}

	/** The installation settings document with the items in the field of the setting key. */
	private void storeItems(Document... items) {
		when(repository.installationValues()).thenReturn(Optional.of(
				new Document("_id", "installation").append("remote", new Document("accounts", List.of(items)))));
	}

}
