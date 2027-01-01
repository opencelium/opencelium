package io.opencelium.core.settings;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.dao.DataAccessResourceFailureException;

import io.opencelium.common.secret.SecretProvider;
import io.opencelium.common.secret.SecretReference;
import io.opencelium.common.tenant.TenantId;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * A failure in the middle of a change of a secret setting leaves no new ciphertext behind when it is certain that the
 * database saved nothing, and keeps the change when only the delete of the replaced secret fails.
 */
@ExtendWith(OutputCaptureExtension.class)
class SettingsServiceFailureTest {

	/** A list setting of the test: accounts at remote systems, each with the password for its address. */
	private static final SettingDefinition ACCOUNTS = new SettingDefinition("remote.accounts", SettingType.LIST,
			List.of(), 0, 10,
			new SettingList(List.of(new SettingList.ItemField("id", SettingType.TEXT, null, 1, 20),
					new SettingList.ItemField("address", SettingType.TEXT, null, 1, 200),
					new SettingList.ItemField("password", SettingType.SECRET, null, 1, 100)), "id", "password",
					"address"),
			null);

	private final SettingRegistry registry = new SettingRegistry(
			List.of(new SettingDefinition("broker.password", SettingType.SECRET, null, 1, 255)));

	private final SettingsRepository repository = mock(SettingsRepository.class);

	private final RecordingSecrets secrets = new RecordingSecrets();

	private final TenantSettingsRepository tenantRepository = mock(TenantSettingsRepository.class);

	private final SettingsService settings = new SettingsService(registry, repository, tenantRepository, secrets);

	@Test
	void changeKeepsTheNewSecretAndWarnsWithItsReferenceWhenTheUpdateStopsWithAnError(CapturedOutput output) {
		String password = "Pw-" + UUID.randomUUID();
		when(repository.change(anyMap(), anyCollection(), anyMap()))
			.thenThrow(new DataAccessResourceFailureException("the connection broke"));

		assertThatThrownBy(() -> settings.change(Map.of("broker", Map.of("password", password))))
			.isExactlyInstanceOf(DataAccessResourceFailureException.class)
			.hasMessage("the connection broke");

		assertThat(secrets.stored).hasSize(1);
		assertThat(secrets.deleted).isEmpty();
		assertThat(output).contains("WARN", "SettingsService", secrets.stored.getFirst().toString())
			.doesNotContain(password);
	}

	@Test
	void resetWritesNoWarningWhenTheUpdateStopsWithAnError(CapturedOutput output) {
		when(repository.change(anyMap(), anyCollection(), anyMap()))
			.thenThrow(new DataAccessResourceFailureException("the connection broke"));

		assertThatThrownBy(() -> settings.change(Map.of("broker", Collections.singletonMap("password", null))))
			.isExactlyInstanceOf(DataAccessResourceFailureException.class);

		assertThat(output).doesNotContain("SettingsService");
	}

	@Test
	void changeDeletesTheNewSecretWhenAParallelChangeSavedTheSameList() {
		when(repository.installationValues()).thenReturn(Optional.empty());
		when(repository.change(anyMap(), anyCollection(), anyMap())).thenThrow(new SettingsChangedException());

		assertThatThrownBy(() -> changeAccounts(account("a"))).isExactlyInstanceOf(SettingsChangedException.class);

		assertThat(secrets.stored).hasSize(1);
		assertThat(secrets.deleted).isEqualTo(secrets.stored);
	}

	@Test
	void changeDeletesTheFirstNewSecretAndUpdatesNothingWhenTheSecondOneDoesNotStore() {
		when(repository.installationValues()).thenReturn(Optional.empty());
		secrets.maxStores = 1;

		assertThatThrownBy(() -> changeAccounts(account("a"), account("b"))).hasMessage("the store failed");

		assertThat(secrets.stored).hasSize(1);
		assertThat(secrets.deleted).isEqualTo(secrets.stored);
		verify(repository, never()).change(anyMap(), anyCollection(), anyMap());
	}

	@Test
	void changeKeepsTheCauseWhenTheDeleteOfTheNewSecretAlsoFails() {
		when(repository.installationValues()).thenReturn(Optional.empty());
		when(repository.change(anyMap(), anyCollection(), anyMap())).thenThrow(new SettingsChangedException());
		secrets.failDeletes = true;

		assertThatThrownBy(() -> changeAccounts(account("a"))).isExactlyInstanceOf(SettingsChangedException.class)
			.satisfies(thrown -> assertThat(thrown.getSuppressed()).singleElement()
				.extracting(Throwable::getMessage)
				.isEqualTo("the delete failed"));
	}

	@Test
	void changeGivesTheNewValuesWhenTheReplacedSecretDoesNotDelete() {
		Document before = new Document("broker",
				new Document("password", new Document("owner", "system").append("id", "old-secret")));
		when(repository.change(anyMap(), anyCollection(), anyMap())).thenReturn(Optional.of(before));
		when(repository.installationValues()).thenReturn(Optional.of(new Document("broker",
				new Document("password", new Document("owner", "system").append("id", "new-secret")))));
		secrets.failDeletes = true;

		var after = settings.change(Map.of("broker", Map.of("password", "Pass-2")));

		assertThat(after).containsExactly(new SettingsService.SettingValue("broker.password", "****", false));
		assertThat(secrets.deleted).containsExactly(new SecretReference(TenantId.SYSTEM, "old-secret"));
	}

	@SafeVarargs
	private void changeAccounts(Map<String, Object>... accounts) {
		new SettingsService(new SettingRegistry(List.of(ACCOUNTS)), repository, tenantRepository, secrets)
			.change(Map.of("remote", Map.of("accounts", List.of(accounts))));
	}

	private static Map<String, Object> account(String id) {
		return Map.of("id", id, "address", "https://" + id + ".example.com", "password",
				UUID.randomUUID().toString());
	}

	/** A secret provider that records each store and each delete, and fails on demand. */
	private static final class RecordingSecrets implements SecretProvider {

		private final List<SecretReference> stored = new ArrayList<>();

		private final Collection<SecretReference> deleted = new ArrayList<>();

		private boolean failDeletes;

		private int maxStores = Integer.MAX_VALUE;

		@Override
		public SecretReference store(TenantId owner, byte[] plaintext) {
			if (stored.size() == maxStores) {
				throw new IllegalStateException("the store failed");
			}
			var reference = new SecretReference(owner, "new-" + stored.size());
			stored.add(reference);
			return reference;
		}

		@Override
		public byte[] read(SecretReference reference) {
			throw new UnsupportedOperationException("a change never reads a secret");
		}

		@Override
		public void delete(SecretReference reference) {
			deleted.add(reference);
			if (failDeletes) {
				throw new IllegalStateException("the delete failed");
			}
		}

	}

}
