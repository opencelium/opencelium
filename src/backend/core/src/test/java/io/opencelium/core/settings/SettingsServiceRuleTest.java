package io.opencelium.core.settings;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.common.secret.SecretProvider;
import io.opencelium.common.secret.SecretReference;
import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.settings.InvalidSettingsException.Problem;
import io.opencelium.core.settings.InvalidSettingsException.SettingError;
import io.opencelium.core.settings.SettingList.ItemField;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.assertj.core.api.InstanceOfAssertFactories.LIST;
import static org.assertj.core.api.InstanceOfAssertFactories.MAP;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The problem that a rule of a feature gives for a value reaches the error response only as a problem code: lower-case
 * letters a to z and hyphens. Each other text of a rule, for example an address from the value of the change, gives
 * the problem {@code invalid-value}, so that no text of a rule reaches the response. The error names each incorrect
 * setting key, also a key that only the rule of its feature refuses.
 * <p>
 * The rule of a list setting gets each item of the change with the default of each field that the item does not give,
 * so that it examines the value that core keeps and uses. It gets the stored value that the check of the kept secrets
 * examined, from the same read of the settings document: a stored value of a later read can have another address for
 * a kept secret.
 */
class SettingsServiceRuleTest {

	private static final String KEY = "remote.address";

	private static final String ACCOUNTS_KEY = "remote.accounts";

	private static final String ADDRESS_A = "https://a.example.com";

	private static final String ADDRESS_B = "https://b.example.com";

	/** A setting without a rule: a port from 1 to 65535. */
	private static final SettingDefinition PORT = new SettingDefinition("remote.port", SettingType.INTEGER, null, 1,
			65535);

	private final SettingsRepository repository = mock(SettingsRepository.class);

	@ParameterizedTest(name = "\"{0}\"")
	@ValueSource(strings = { "https://x.example.com", "No-Discovery-Document", "no_discovery_document", "error-404",
			"no discovery document", "" })
	void changeGivesInvalidValueWhenTheProblemOfTheRuleIsNotAProblemCode(String problem) {
		SettingsService settings = withRuleThatRefusesWith(problem);

		InvalidSettingsException refused = catchThrowableOfType(InvalidSettingsException.class,
				() -> settings.change(Map.of("remote", Map.of("address", "https://x.example.com/realms/oc"))));

		assertThat(refused).as("the refusal of the change").isNotNull();
		assertThat(refused.errors()).containsExactly(new SettingError(KEY, Problem.INVALID_VALUE));
	}

	@Test
	void changeNamesEachIncorrectKeyWhenOneKeyHasNoFormAndTheRuleOfAnotherRefusesIt() {
		SettingsService settings = withRuleThatRefusesWith("no-discovery-document");

		InvalidSettingsException refused = catchThrowableOfType(InvalidSettingsException.class,
				() -> settings
						.change(Map.of("remote", Map.of("address", "https://x.example.com/realms/oc", "port", 0))));

		assertThat(refused).as("the refusal of the change").isNotNull();
		assertThat(refused.errors()).containsExactly(new SettingError(KEY, "no-discovery-document"),
				new SettingError(PORT.key(), Problem.INVALID_VALUE));
	}

	@Test
	void changeGivesTheRuleEachItemWithTheDefaultsOfTheFieldsThatTheItemDoesNotGive() {
		RecordingRule rule = new RecordingRule();
		SettingsService settings = withAccounts(rule);
		Map<String, Object> withoutOptions = account("a", ADDRESS_A, newPassword());
		Map<String, Object> withOptions = account("b", ADDRESS_B, newPassword());
		withOptions.put("timeout", 9);
		withOptions.put("active", true);

		InvalidSettingsException refused = catchThrowableOfType(InvalidSettingsException.class,
				() -> settings.change(Map.of("remote", Map.of("accounts", List.of(withoutOptions, withOptions)))));

		assertThat(refused).as("the refusal of the change").isNotNull();
		assertThat(refused.errors()).containsExactly(new SettingError(ACCOUNTS_KEY, RecordingRule.PROBLEM));
		assertThat(rule.value).asInstanceOf(LIST).hasSize(2);
		assertThat(((List<?>) rule.value).get(0)).as("the item without the fields that have a default")
			.asInstanceOf(MAP)
			.containsEntry("id", "a")
			.containsEntry("address", ADDRESS_A)
			.containsEntry("timeout", 5)
			.containsEntry("active", false);
		assertThat(((List<?>) rule.value).get(1)).as("the item with the fields that have a default")
			.asInstanceOf(MAP)
			.containsEntry("id", "b")
			.containsEntry("address", ADDRESS_B)
			.containsEntry("timeout", 9)
			.containsEntry("active", true);
	}

	@Test
	void changeGivesTheRuleTheStoredValueThatTheCheckOfTheKeptSecretsExamined() {
		RecordingRule rule = new RecordingRule();
		SettingsService settings = withAccounts(rule);
		// The first read has the address of the change, so the item keeps its secret. A later read has another
		// address for the same item: a rule that gets it examines a value that the check of the kept secrets did not.
		String keptSecretId = UUID.randomUUID().toString();
		when(repository.installationValues())
			.thenReturn(Optional.of(settingsDocument(storedAccount("a", ADDRESS_A, keptSecretId))))
			.thenReturn(Optional.of(settingsDocument(storedAccount("a", ADDRESS_B, UUID.randomUUID().toString()))));

		InvalidSettingsException refused = catchThrowableOfType(InvalidSettingsException.class,
				() -> settings
						.change(Map.of("remote", Map.of("accounts", List.of(account("a", ADDRESS_A, null))))));

		assertThat(refused).as("the refusal of the change").isNotNull();
		assertThat(refused.errors()).containsExactly(new SettingError(ACCOUNTS_KEY, RecordingRule.PROBLEM));
		// The rule gets the stored item as a feature reads it: the secret reference itself in the secret field, not
		// the form of the settings document, so that no feature parses that form.
		assertThat(rule.stored).as("the stored value that the rule got")
			.asInstanceOf(LIST)
			.singleElement()
			.asInstanceOf(MAP)
			.containsEntry("id", "a")
			.containsEntry("address", ADDRESS_A)
			.containsEntry("password", new SecretReference(TenantId.SYSTEM, keptSecretId));
	}

	/**
	 * The settings service with 1 text setting whose rule accepts each value in {@link SettingRule#validate} and
	 * refuses it with the problem, and 1 port setting without a rule.
	 */
	private SettingsService withRuleThatRefusesWith(String problem) {
		SettingRule rule = new SettingRule() {

			@Override
			public boolean validate(Object value) {
				return true;
			}

			@Override
			public Optional<String> problemOf(Object value, Object stored) {
				return Optional.of(problem);
			}

		};
		var definition = new SettingDefinition(KEY, SettingType.TEXT, null, 1, 200, null, rule);
		return new SettingsService(new SettingRegistry(List.of(definition, PORT)), repository,
				mock(TenantSettingsRepository.class), mock(SecretProvider.class));
	}

	/**
	 * The settings service with 1 list setting of accounts at remote systems and the rule. An account has the password
	 * for its address as its secret, and 2 fields with a default: a timeout of 5 and the option {@code active}, which
	 * is off.
	 */
	private SettingsService withAccounts(SettingRule rule) {
		var accounts = new SettingDefinition(ACCOUNTS_KEY, SettingType.LIST, List.of(), 0, 10,
				new SettingList(List.of(new ItemField("id", SettingType.TEXT, null, 1, 20),
						new ItemField("address", SettingType.TEXT, null, 1, 200),
						new ItemField("password", SettingType.SECRET, null, 1, 100),
						new ItemField("timeout", SettingType.INTEGER, 5, 1, 30),
						new ItemField("active", SettingType.BOOLEAN, false, 0, 0)), "id", "password", "address"),
				rule);
		return new SettingsService(new SettingRegistry(List.of(accounts)), repository,
				mock(TenantSettingsRepository.class), mock(SecretProvider.class));
	}

	/** An account of a change, as the JSON parser gives it; without a password when it is null. */
	private static Map<String, Object> account(String id, String address, String password) {
		Map<String, Object> account = new LinkedHashMap<>();
		account.put("id", id);
		account.put("address", address);
		if (password != null) {
			account.put("password", password);
		}
		return account;
	}

	/** An account as the settings document keeps it, with a secret reference of the installation. */
	private static Document storedAccount(String id, String address, String secretId) {
		return new Document("id", id).append("address", address)
			.append("password", new Document("owner", "system").append("id", secretId));
	}

	/** The settings document of the installation with the accounts in the field of the setting key. */
	private static Document settingsDocument(Document... accounts) {
		return new Document("remote", new Document("accounts", List.of(accounts)));
	}

	/** A new random password, so that no password is fixed in the code. */
	private static String newPassword() {
		return UUID.randomUUID().toString();
	}

	/**
	 * A rule that accepts each value in {@link SettingRule#validate}, records the value and the stored value that the
	 * settings service gives it, and refuses the change with its own problem, so that nothing changes.
	 */
	private static final class RecordingRule implements SettingRule {

		static final String PROBLEM = "recorded-by-the-test";

		private Object value;

		private Object stored;

		@Override
		public boolean validate(Object value) {
			return true;
		}

		@Override
		public Optional<String> problemOf(Object value, Object stored) {
			this.value = value;
			this.stored = stored;
			return Optional.of(PROBLEM);
		}

	}

}
