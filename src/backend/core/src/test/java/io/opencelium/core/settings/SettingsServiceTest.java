package io.opencelium.core.settings;

import java.nio.file.Path;
import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import java.util.stream.Stream;

import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import io.opencelium.common.secret.SecretProvider;
import io.opencelium.core.settings.InvalidSettingsException.Problem;
import io.opencelium.core.settings.InvalidSettingsException.SettingError;
import io.opencelium.core.settings.SettingList.ItemField;
import io.opencelium.core.settings.SettingsService.SettingValue;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.MongoIntegrationTest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.assertj.core.api.InstanceOfAssertFactories.LIST;
import static org.assertj.core.api.InstanceOfAssertFactories.MAP;

/**
 * A change of the settings applies all its values or none, and the database keeps only the values that are different
 * from the default.
 * <p>
 * An item of a list setting can have an optional field without a default: an item without it is valid, and the
 * database keeps no value for it. The secret of an item can need a field of the item: an item that gives a secret
 * without that field is not valid, and an item without that field has no secret, so that core deletes the secret
 * that the stored item kept. An item that gives the field keeps its secret with the same address, and must give the
 * secret again with a new address. The list of these cases is a list of accounts at remote systems, each with an
 * optional username and a password that needs the username; the settings service of the cases keeps it with the
 * repository and the secret storage of the application.
 */
@MongoIntegrationTest
class SettingsServiceTest {

	private static final String ACCOUNTS = "remote.accounts";

	private static final String ADDRESS_A = "https://a.example.com";

	private static final String ADDRESS_B = "https://b.example.com";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, SettingsServiceTest.class, () -> dataDir);
	}

	@Autowired
	SettingsService settings;

	@Autowired
	SettingsRepository repository;

	@Autowired
	TenantDocuments documents;

	@Autowired
	SecretProvider secrets;

	@Autowired
	MongoTemplate mongo;

	@BeforeEach
	void removeTheSettingsOfAnotherTest() {
		mongo.getCollection("settings").deleteMany(new Document());
		mongo.getCollection("secrets").deleteMany(new Document());
	}

	@Test
	void changeSetsEachNewValueWhenEachValueIsValid() {
		List<SettingValue> after = settings.change(Map.of("broker", Map.of("host", "rabbit.internal", "port", 5673)));

		assertThat(after).contains(new SettingValue("broker.host", "rabbit.internal", false),
				new SettingValue("broker.port", 5673, false), new SettingValue("broker.virtual-host", "/", true));
		assertThat(settings.read()).isEqualTo(after);
		assertThat(broker()).isEqualTo(new Document("host", "rabbit.internal").append("port", 5673));
	}

	@Test
	void changeRemovesTheFieldWhenTheNewValueIsTheDefault() {
		settings.change(Map.of("broker", Map.of("host", "rabbit.internal", "virtual-host", "/oc")));

		List<SettingValue> after = settings.change(Map.of("broker", Map.of("virtual-host", "/")));

		assertThat(after).contains(new SettingValue("broker.virtual-host", "/", true));
		assertThat(broker()).isEqualTo(new Document("host", "rabbit.internal"));
	}

	@Test
	void changeChangesNothingWhenOneValueIsNotValid() {
		settings.change(Map.of("broker", Map.of("host", "rabbit.internal")));
		Map<String, Object> broker = new LinkedHashMap<>();
		broker.put("host", "other.internal");
		broker.put("port", 0);
		broker.put("vhost", "x");
		Map<String, Object> change = Map.of("broker", broker);

		InvalidSettingsException refused = catchThrowableOfType(InvalidSettingsException.class,
				() -> settings.change(change));

		assertThat(refused.errors()).containsExactly(new SettingError("broker.port", Problem.INVALID_VALUE),
				new SettingError("broker.vhost", Problem.UNKNOWN_KEY));
		assertThat(refused).hasMessageNotContaining("other.internal");
		assertThat(broker()).isEqualTo(new Document("host", "rabbit.internal"));
	}

	@Test
	void changeKeepsTheOptionalFieldOnlyForTheItemThatGivesItWhenTheFieldHasNoDefault() {
		SettingsService service = withAccounts();

		List<SettingValue> after = service
			.change(accounts(account("a", ADDRESS_A, "alice", null), account("b", ADDRESS_B, null, null)));

		assertThat(after).singleElement().extracting(SettingValue::value).asInstanceOf(LIST).hasSize(2).first()
			.asInstanceOf(MAP).containsEntry("username", "alice");
		List<Document> stored = storedAccounts();
		assertThat(stored).hasSize(2);
		assertThat(stored.get(0)).as("the item with the optional field").containsEntry("username", "alice");
		assertThat(stored.get(1)).as("the item without the optional field").doesNotContainKey("username");
	}

	@Test
	void changeRefusesAnItemWithASecretWhenTheItemHasNotTheFieldThatTheSecretNeeds() {
		SettingsService service = withAccounts();
		Map<String, Object> change = accounts(account("a", ADDRESS_A, null, newPassword()));

		InvalidSettingsException refused = catchThrowableOfType(InvalidSettingsException.class,
				() -> service.change(change));

		assertThat(refused).as("the refusal of the change").isNotNull();
		assertThat(refused.errors()).extracting(SettingError::key).containsExactly(ACCOUNTS);
		assertThat(mongo.getCollection("settings").countDocuments()).as("the settings documents").isZero();
		assertThat(mongo.getCollection("secrets").countDocuments()).as("the secrets").isZero();
	}

	@Test
	void changeDeletesTheKeptSecretWhenTheItemHasNotTheFieldThatTheSecretNeeds() {
		SettingsService service = withAccounts();
		service.change(accounts(account("a", ADDRESS_A, "alice", newPassword())));
		assertThat(mongo.getCollection("secrets").countDocuments()).as("the secrets before the change").isOne();

		service.change(accounts(account("a", ADDRESS_A, null, null)));

		assertThat(storedAccounts()).singleElement().satisfies(item -> assertThat(item).as("the stored item")
			.containsEntry("address", ADDRESS_A)
			.doesNotContainKey("username")
			.doesNotContainKey("password"));
		assertThat(mongo.getCollection("secrets").countDocuments()).as("the secrets").isZero();
	}

	@Test
	void changeKeepsTheSecretWhenTheItemGivesTheFieldThatTheSecretNeedsAndTheSameAddress() {
		SettingsService service = withAccounts();
		service.change(accounts(account("a", ADDRESS_A, "alice", newPassword())));
		String secretId = theOnlySecretId();

		List<SettingValue> after = service.change(accounts(account("a", ADDRESS_A, "alice", null)));

		assertThat(after).singleElement().extracting(SettingValue::value).asInstanceOf(LIST).singleElement()
			.asInstanceOf(MAP).containsEntry("password", SettingsService.MASK);
		assertThat(theOnlySecretId()).as("the kept secret").isEqualTo(secretId);
		assertThat(storedAccounts()).singleElement().satisfies(item -> assertThat(item.get("password", Document.class))
			.as("the secret reference of the stored item").containsEntry("id", secretId));
	}

	@Test
	void changeRefusesAnItemWithoutASecretWhenTheItemGivesTheFieldThatTheSecretNeedsAndANewAddress() {
		SettingsService service = withAccounts();
		service.change(accounts(account("a", ADDRESS_A, "alice", newPassword())));
		String secretId = theOnlySecretId();
		Map<String, Object> change = accounts(account("a", ADDRESS_B, "alice", null));

		InvalidSettingsException refused = catchThrowableOfType(InvalidSettingsException.class,
				() -> service.change(change));

		assertThat(refused).as("the refusal of the change").isNotNull();
		assertThat(refused.errors()).extracting(SettingError::key).containsExactly(ACCOUNTS);
		assertThat(storedAccounts()).singleElement().satisfies(item -> assertThat(item).as("the stored item")
			.containsEntry("address", ADDRESS_A));
		assertThat(theOnlySecretId()).as("the kept secret").isEqualTo(secretId);
	}

	static Stream<Map<String, Object>> newAddresses() {
		return Stream.of(Map.of("host", "attacker.example"), Collections.singletonMap("port", null));
	}

	/**
	 * The service examines the permission of the sender again after the kept secrets and before the write, so a change at
	 * that examination is a parallel change between them. Without a password the new address is permitted, but then the
	 * parallel change gives a password for the old address.
	 */
	@ParameterizedTest
	@MethodSource("newAddresses")
	void changeGivesSettingsChangedWhenAPasswordComesBeforeTheWriteOfANewAddress(Map<String, Object> newAddress) {
		settings.change(Map.of("broker", Map.of("host", "rabbit.internal", "port", 5673)));
		AtomicInteger examinations = new AtomicInteger();
		Supplier<Set<SettingOwner>> permitted = () -> {
			if (examinations.incrementAndGet() == 2) {
				settings.change(Map.of("broker", Map.of("password", newPassword())));
			}
			return EnumSet.of(SettingOwner.INSTALLATION);
		};

		assertThatExceptionOfType(SettingsChangedException.class)
			.isThrownBy(() -> settings.change(Map.of("broker", newAddress), permitted));

		assertThat(broker()).as("the stored broker settings").containsEntry("host", "rabbit.internal")
			.containsEntry("port", 5673).containsKey("password");
	}

	/**
	 * A settings service with the repository and the secret storage of the application, and 1 list setting of the
	 * installation: accounts at remote systems, each with an ID, an address, an optional username without a default,
	 * and a password for the address that needs the username.
	 */
	private SettingsService withAccounts() {
		SettingList list = new SettingList(List.of(new ItemField("id", SettingType.TEXT, null, 1, 20),
				new ItemField("address", SettingType.TEXT, null, 1, 200),
				ItemField.optional("username", SettingType.TEXT, 1, 100),
				new ItemField("password", SettingType.SECRET, null, 1, 100)), "id", "password", "address")
			.withSecretNeeding("username");
		SettingDefinition definition = new SettingDefinition(ACCOUNTS, SettingType.LIST, List.of(), 0, 10, list, null);
		return new SettingsService(new SettingRegistry(List.of(definition)), repository,
				new TenantSettingsRepository(documents), secrets);
	}

	/** The change of the accounts, in the setting group of the setting key. */
	private static Map<String, Object> accounts(Map<?, ?>... accounts) {
		return Map.of("remote", Map.of("accounts", List.of(accounts)));
	}

	/** An account of a change, as the JSON parser gives it; without a username or a password when it is null. */
	private static Map<String, Object> account(String id, String address, String username, String password) {
		Map<String, Object> account = new LinkedHashMap<>();
		account.put("id", id);
		account.put("address", address);
		if (username != null) {
			account.put("username", username);
		}
		if (password != null) {
			account.put("password", password);
		}
		return account;
	}

	/** The accounts in the settings document, in the field of the setting key. */
	private List<Document> storedAccounts() {
		Document installation = mongo.getCollection("settings").find(new Document("_id", "installation")).first();
		assertThat(installation).as("the settings document").isNotNull();
		Document remote = installation.get("remote", Document.class);
		assertThat(remote).as("the field of the setting group").isNotNull();
		return remote.getList("accounts", Document.class);
	}

	/** The ID of the 1 secret of the secrets collection; the assertion fails when the collection has another number. */
	private String theOnlySecretId() {
		assertThat(mongo.getCollection("secrets").countDocuments()).as("the number of secrets").isOne();
		return mongo.getCollection("secrets").find().first().getString("_id");
	}

	/** A new random password, so that no password is fixed in the code. */
	private static String newPassword() {
		return "Pw-" + UUID.randomUUID();
	}

	/** The subdocument of the broker settings in the database, or {@code null} when there is none. */
	private Document broker() {
		Document installation = mongo.getCollection("settings").find(new Document("_id", "installation")).first();
		return installation == null ? null : installation.get("broker", Document.class);
	}

}
