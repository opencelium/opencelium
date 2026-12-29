package io.opencelium.core.settings;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.invocation.InvocationOnMock;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import io.opencelium.common.secret.SecretProvider;
import io.opencelium.common.secret.SecretReference;
import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.TenantTasks;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.spy;

@MongoIntegrationTest
class SettingsUnknownResultTest {

	private static final String KEY = "key";

	private static final String ACCOUNTS = ParallelSettingsChanges.ACCOUNTS;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, SettingsUnknownResultTest.class, () -> dataDir);
	}

	@Autowired
	SettingsRepository repository;

	@Autowired
	TenantDocuments documents;

	@Autowired
	SecretProvider secrets;

	@Autowired
	TenantRunner tenantRunner;

	private TenantSettingsRepository tenantRepository;

	private SettingsService settings;

	private boolean connectionBreaksAfterTheUpdate;

	@BeforeEach
	void makeTheService() {
		tenantRepository = new TenantSettingsRepository(documents);
		SettingsRepository watched = spy(repository);
		TenantSettingsRepository tenantWatched = spy(tenantRepository);
		doAnswer(this::update).when(watched).change(any(), any(), any());
		doAnswer(this::update).when(tenantWatched).change(any(), any(), any(), any());
		settings = new SettingsService(new SettingRegistry(List.of(keyOf(SettingOwner.INSTALLATION),
				keyOf(SettingOwner.TENANT), ParallelSettingsChanges.accountsOf(SettingOwner.INSTALLATION, null),
				ParallelSettingsChanges.accountsOf(SettingOwner.TENANT, null))), watched, tenantWatched, secrets);
	}

	@ParameterizedTest
	@EnumSource(SettingOwner.class)
	void changeKeepsTheSecretsThatTheSettingsNameWhenTheConnectionBreaksAfterTheUpdate(SettingOwner owner) {
		change(owner, "Pw-first-" + UUID.randomUUID(), "Pw-first-" + UUID.randomUUID());
		String key = "Pw-new-" + UUID.randomUUID();
		String password = "Pw-new-" + UUID.randomUUID();
		connectionBreaksAfterTheUpdate = true;

		assertThatExceptionOfType(DataAccessResourceFailureException.class)
			.isThrownBy(() -> change(owner, key, password));

		Document stored = storedSettings(owner);
		assertThat(secretOf(stored.get(KEY))).isEqualTo(key);
		assertThat(stored.getList(ACCOUNTS, Document.class)).singleElement()
			.satisfies(account -> assertThat(secretOf(account.get("password"))).isEqualTo(password));
	}

	private Object update(InvocationOnMock update) throws Throwable {
		Object before = update.callRealMethod();
		if (connectionBreaksAfterTheUpdate) {
			throw new DataAccessResourceFailureException("The connection broke before the answer.");
		}
		return before;
	}

	private void change(SettingOwner owner, String key, String password) {
		Map<String, Object> members = Map.of(KEY, key, ACCOUNTS,
				List.of(ParallelSettingsChanges.account("a", "label", password)));
		inTheTenant(() -> settings.change(Map.of(ParallelSettingsChanges.groupOf(owner), members),
				() -> EnumSet.of(owner)));
	}

	private Document storedSettings(SettingOwner owner) {
		Document values = switch (owner) {
			case INSTALLATION -> repository.installationValues().orElseThrow();
			case TENANT -> inTheTenant(() -> tenantRepository.values(TenantId.SELF_HOST).orElseThrow());
		};
		return values.get(ParallelSettingsChanges.groupOf(owner), Document.class);
	}

	private String secretOf(Object stored) {
		SecretReference reference = SettingsService.referenceOf(stored).orElseThrow();
		return new String(inTheTenant(() -> secrets.read(reference)), StandardCharsets.UTF_8);
	}

	private <T> T inTheTenant(Supplier<T> step) {
		return TenantTasks.call(tenantRunner, TenantId.SELF_HOST, step);
	}

	private static SettingDefinition keyOf(SettingOwner owner) {
		return new SettingDefinition(ParallelSettingsChanges.groupOf(owner) + "." + KEY, SettingType.SECRET, null, 1,
				100, null, null, owner);
	}

}
