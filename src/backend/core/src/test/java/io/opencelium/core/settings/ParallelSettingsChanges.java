package io.opencelium.core.settings;

import java.nio.charset.StandardCharsets;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

import org.bson.Document;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.invocation.InvocationOnMock;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.UpdateDefinition;

import io.opencelium.common.secret.SecretProvider;
import io.opencelium.common.secret.SecretReference;
import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.settings.SettingList.ItemField;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.TenantTasks;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.spy;

/// The parallel change runs in full inside the first one, at the moment that the case names, so no case depends on the
/// speed of a thread.
abstract class ParallelSettingsChanges {

	static final String ACCOUNTS = "accounts";

	private static final String KEY = "key";

	private static final String FIRST = "Pw-first-" + UUID.randomUUID();

	private static final String PARALLEL = "Pw-parallel-" + UUID.randomUUID();

	private static final String LAST = "Pw-last-" + UUID.randomUUID();

	@Autowired
	SettingsRepository repository;

	@Autowired
	TenantDocuments documents;

	@Autowired
	SecretProvider secrets;

	@Autowired
	TenantRunner tenantRunner;

	private final ParallelChange duringTheRule = new ParallelChange();

	private final ParallelChange beforeTheTenantUpdate = new ParallelChange();

	private SettingRegistry registry;

	private SettingsService settings;

	abstract TenantId tenant();

	abstract MongoTemplate databaseOf(SettingOwner owner);

	@BeforeEach
	void makeTheService() {
		TenantDocuments watched = spy(documents);
		doAnswer(this::afterTheParallelChange).when(watched).update(eq(TenantSettingsDocument.class), any(), any());
		doAnswer(this::afterTheParallelChange).when(watched)
			.findAndModify(eq(TenantSettingsDocument.class), any(), any());
		registry = new SettingRegistry(List.of(accountsOf(SettingOwner.INSTALLATION, duringTheRule),
				accountsOf(SettingOwner.TENANT, duringTheRule), keyOf(SettingOwner.INSTALLATION),
				keyOf(SettingOwner.TENANT)));
		settings = new SettingsService(registry, repository, new TenantSettingsRepository(watched), secrets);
	}

	@AfterEach
	void removeTheSettings() {
		for (SettingOwner owner : SettingOwner.values()) {
			for (String collection : List.of("settings", "secrets", "tenant_settings", "tenant_secrets")) {
				databaseOf(owner).getCollection(collection).deleteMany(new Document());
			}
		}
	}

	@ParameterizedTest
	@EnumSource(SettingOwner.class)
	void changeStopsAndKeepsOnlyTheParallelChangeWhenItReplacesTheKeptSecret(SettingOwner owner) {
		change(owner, ACCOUNTS, List.of(account("a", "before", FIRST)));
		duringTheRule.is(() -> change(owner, ACCOUNTS, List.of(account("a", "parallel", PARALLEL))));

		assertThatExceptionOfType(SettingsChangedException.class).isThrownBy(
				() -> change(owner, ACCOUNTS, List.of(account("a", "last", null), account("b", "last", LAST))));

		assertOnlyTheParallelAccount(owner);
	}

	@ParameterizedTest
	@EnumSource(SettingOwner.class)
	void changeStopsAndKeepsOnlyTheParallelChangeWhenItMakesTheList(SettingOwner owner) {
		duringTheRule.is(() -> change(owner, ACCOUNTS, List.of(account("a", "parallel", PARALLEL))));

		assertThatExceptionOfType(SettingsChangedException.class)
			.isThrownBy(() -> change(owner, ACCOUNTS, List.of(account("a", "last", LAST))));

		assertOnlyTheParallelAccount(owner);
	}

	@ParameterizedTest
	@EnumSource(SettingOwner.class)
	void changeStopsAndKeepsNoListWhenAParallelChangeResetsTheList(SettingOwner owner) {
		change(owner, ACCOUNTS, List.of(account("a", "before", FIRST)));
		duringTheRule.is(() -> change(owner, ACCOUNTS, null));

		assertThatExceptionOfType(SettingsChangedException.class)
			.isThrownBy(() -> change(owner, ACCOUNTS, List.of(account("a", "last", null))));

		assertNoAccounts(owner);
	}

	@ParameterizedTest
	@EnumSource(SettingOwner.class)
	void changeToTheDefaultAppliesWhenAParallelChangeReplacesTheSecret(SettingOwner owner) {
		change(owner, ACCOUNTS, List.of(account("a", "before", FIRST)));
		duringTheRule.is(() -> change(owner, ACCOUNTS, List.of(account("a", "parallel", PARALLEL))));

		change(owner, ACCOUNTS, List.of());

		assertNoAccounts(owner);
	}

	@ParameterizedTest
	@EnumSource(SettingOwner.class)
	void changeAppliesWithTheParallelChangeWhenThatOneChangesAnotherSetting(SettingOwner owner) {
		change(owner, ACCOUNTS, List.of(account("a", "before", FIRST)));
		duringTheRule.is(() -> change(owner, KEY, PARALLEL));

		change(owner, ACCOUNTS, List.of(account("a", "last", null)));

		assertThat(storedAccounts(owner)).singleElement()
			.satisfies(item -> assertThat(item).containsEntry("label", "last"))
			.satisfies(item -> assertThat(secretOf(item.get("password"))).isEqualTo(FIRST));
		assertThat(secretOf(stored(owner, KEY))).isEqualTo(PARALLEL);
		assertThat(numberOfSecrets(owner)).as("the kept secrets").isEqualTo(2);
	}

	@Test
	void changeAppliesWhenAParallelChangeOfAnotherSettingMakesTheDocumentOfTheInstallation() {
		MongoTemplate watched = spy(databaseOf(SettingOwner.INSTALLATION));
		SettingsService parallel = settings;
		// The database gives this error to the second of 2 changes that find no document at the same time.
		doAnswer(_ -> {
			change(parallel, SettingOwner.INSTALLATION, KEY, PARALLEL);
			throw new DuplicateKeyException("The document exists.");
		}).doCallRealMethod()
			.when(watched)
			.findAndModify(any(Query.class), any(UpdateDefinition.class), any(FindAndModifyOptions.class),
					eq(Document.class), eq(SettingsRepository.COLLECTION));
		settings = new SettingsService(registry, new SettingsRepository(watched),
				new TenantSettingsRepository(documents), secrets);

		change(SettingOwner.INSTALLATION, ACCOUNTS, List.of(account("a", "last", LAST)));

		assertThat(storedAccounts(SettingOwner.INSTALLATION)).singleElement()
			.satisfies(item -> assertThat(secretOf(item.get("password"))).isEqualTo(LAST));
		assertThat(secretOf(stored(SettingOwner.INSTALLATION, KEY))).isEqualTo(PARALLEL);
		assertThat(numberOfSecrets(SettingOwner.INSTALLATION)).as("the kept secrets").isEqualTo(2);
	}

	@Test
	void resetLeavesNoSecretWhenAParallelChangeReplacesItDirectlyBeforeTheTenantUpdate() {
		change(SettingOwner.TENANT, ACCOUNTS, List.of(account("a", "before", FIRST)));
		beforeTheTenantUpdate
			.is(() -> change(SettingOwner.TENANT, ACCOUNTS, List.of(account("a", "parallel", PARALLEL))));

		change(SettingOwner.TENANT, ACCOUNTS, null);

		assertNoAccounts(SettingOwner.TENANT);
	}

	@Test
	void changeLeavesOneSecretWhenAParallelChangeReplacesItDirectlyBeforeTheTenantUpdate() {
		change(SettingOwner.TENANT, KEY, FIRST);
		beforeTheTenantUpdate.is(() -> change(SettingOwner.TENANT, KEY, PARALLEL));

		change(SettingOwner.TENANT, KEY, LAST);

		assertThat(secretOf(stored(SettingOwner.TENANT, KEY))).isEqualTo(LAST);
		assertThat(numberOfSecrets(SettingOwner.TENANT)).as("the kept secrets").isOne();
	}

	private Object afterTheParallelChange(InvocationOnMock write) throws Throwable {
		beforeTheTenantUpdate.run();
		return write.callRealMethod();
	}

	private void change(SettingOwner owner, String name, @Nullable Object value) {
		change(settings, owner, name, value);
	}

	private void change(SettingsService service, SettingOwner owner, String name, @Nullable Object value) {
		Map<String, @Nullable Object> members = new LinkedHashMap<>();
		members.put(name, value);
		inTheTenant(() -> service.change(Map.of(groupOf(owner), members), () -> EnumSet.of(owner)));
	}

	private void assertNoAccounts(SettingOwner owner) {
		assertThat(stored(owner, ACCOUNTS)).isNull();
		assertThat(numberOfSecrets(owner)).as("the kept secrets").isZero();
	}

	private void assertOnlyTheParallelAccount(SettingOwner owner) {
		assertThat(storedAccounts(owner)).singleElement()
			.satisfies(item -> assertThat(item).containsEntry("label", "parallel"))
			.satisfies(item -> assertThat(secretOf(item.get("password"))).isEqualTo(PARALLEL));
		assertThat(numberOfSecrets(owner)).as("the kept secrets").isOne();
	}

	private List<Document> storedAccounts(SettingOwner owner) {
		return ((List<?>) stored(owner, ACCOUNTS)).stream().map(Document.class::cast).toList();
	}

	private @Nullable Object stored(SettingOwner owner, String name) {
		return switch (owner) {
			case INSTALLATION -> storedValue(owner, "settings", List.of(groupOf(owner), name));
			case TENANT -> storedValue(owner, "tenant_settings", List.of("values", groupOf(owner), name));
		};
	}

	private @Nullable Object storedValue(SettingOwner owner, String collection, List<String> path) {
		Document document = databaseOf(owner).getCollection(collection).find().first();
		assertThat(document).as("the settings document").isNotNull();
		return document.getEmbedded(path, Object.class);
	}

	private String secretOf(Object stored) {
		SecretReference reference = SettingsService.referenceOf(stored).orElseThrow();
		return new String(inTheTenant(() -> secrets.read(reference)), StandardCharsets.UTF_8);
	}

	private long numberOfSecrets(SettingOwner owner) {
		return databaseOf(owner).getCollection(switch (owner) {
			case INSTALLATION -> "secrets";
			case TENANT -> "tenant_secrets";
		}).countDocuments();
	}

	private <T> T inTheTenant(Supplier<T> step) {
		return TenantTasks.call(tenantRunner, tenant(), step);
	}

	static Map<String, Object> account(String id, String label, @Nullable String password) {
		Map<String, Object> account = new LinkedHashMap<>();
		account.put("id", id);
		account.put("address", "https://" + id + ".example.com");
		account.put("label", label);
		account.put("hosts", List.of(id + ".example.com", "other.example.com"));
		account.put("roles",
				List.of(Map.of("group", "admins", "role", "ADMIN"), Map.of("group", "all", "role", "MEMBER")));
		if (password != null) {
			account.put("password", password);
		}
		return account;
	}

	static SettingDefinition accountsOf(SettingOwner owner, SettingRule rule) {
		SettingList list = new SettingList(List.of(new ItemField("id", SettingType.TEXT, null, 1, 20),
				new ItemField("address", SettingType.TEXT, null, 1, 200),
				new ItemField("label", SettingType.TEXT, null, 1, 20), ItemField.textList("hosts", 1, 100, 0, 5),
				ItemField.subItemList("roles", List.of("group", "role"), 1, 20, 0, 5),
				new ItemField("password", SettingType.SECRET, null, 1, 100)), "id", "password", "address");
		return new SettingDefinition(groupOf(owner) + "." + ACCOUNTS, SettingType.LIST, List.of(), 0, 5, list, rule,
				owner);
	}

	private static SettingDefinition keyOf(SettingOwner owner) {
		return new SettingDefinition(groupOf(owner) + "." + KEY, SettingType.SECRET, null, 1, 100, null, null, owner);
	}

	static String groupOf(SettingOwner owner) {
		return switch (owner) {
			case INSTALLATION -> "remote";
			case TENANT -> "team";
		};
	}

	/// Runs only 1 time, so that the parallel change does not start itself again.
	static final class ParallelChange implements SettingRule {

		private Optional<Runnable> change = Optional.empty();

		void is(Runnable parallel) {
			change = Optional.of(parallel);
		}

		void run() {
			Optional<Runnable> next = change;
			change = Optional.empty();
			next.ifPresent(Runnable::run);
		}

		@Override
		public boolean validate(Object value) {
			run();
			return true;
		}

	}

}
