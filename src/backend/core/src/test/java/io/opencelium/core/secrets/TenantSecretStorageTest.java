package io.opencelium.core.secrets;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import org.bson.Document;
import org.bson.types.Binary;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import io.opencelium.common.secret.SecretProvider;
import io.opencelium.common.secret.SecretReference;
import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.secrets.keys.DekWrapper;
import io.opencelium.core.secrets.keys.RootKey;
import io.opencelium.core.secrets.keys.WrappedDek;
import io.opencelium.core.tenant.NoCurrentTenantException;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.Bytes;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.TenantTasks;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.data.mongodb.core.query.Criteria.where;

/**
 * The secret provider keeps a secret of the current tenant as 1 document of the {@code tenant_secrets} collection,
 * encrypted with the DEK of that tenant, and makes that DEK at the first secret of the tenant. The steps run through
 * the tenant runner for the self-host tenant, as a request or a background task runs; the test reads the stored
 * documents with the plain template. Each test starts without a DEK and without a secret of the tenant.
 */
@MongoIntegrationTest
class TenantSecretStorageTest {

	private static final TenantId TENANT = TenantId.SELF_HOST;

	private static final String TENANT_SECRETS = "tenant_secrets";

	private static final String SECRETS = "secrets";

	private static final String TENANT_ID = "tenantId";

	private static final String VALUE = "tenant-value";

	/** Each round starts without a DEK of the tenant and stores its first secrets at the same time. */
	private static final int PARALLEL_ROUNDS = 10;

	private static final int PARALLEL_STORES = 4;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, TenantSecretStorageTest.class, () -> dataDir);
	}

	@Autowired
	SecretProvider secrets;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	MongoTemplate mongo;

	@Autowired
	DekWrapper wrapper;

	@Autowired
	RootKey rootKey;

	@BeforeEach
	void removeTheDekAndTheSecretsOfTheTenant() {
		mongo.remove(Query.query(where(TENANT_ID).ne(TenantId.SYSTEM.value())), WrappedDek.COLLECTION);
		mongo.remove(new Query(), TENANT_SECRETS);
	}

	@Test
	void storeKeepsOnlyTheCiphertextInTenantSecretsWhenTheOwnerIsTheCurrentTenant() {
		byte[] plaintext = bytes(VALUE);

		SecretReference reference = inTheTenant(() -> secrets.store(TENANT, plaintext.clone()));

		assertThat(reference.owner()).isEqualTo(TENANT);
		Document stored = tenantSecret(reference.id());
		assertThat(stored).as("the document in tenant_secrets").isNotNull();
		assertThat(stored.getString(TENANT_ID)).isEqualTo(TENANT.value());
		assertThat(stored.getInteger("dekVersion")).isEqualTo(1);
		assertThat(stored.get("iv", Binary.class).getData()).hasSize(12);
		byte[] ciphertext = stored.get("ciphertext", Binary.class).getData();
		assertThat(ciphertext).as("the encrypted value and the 16-byte GCM tag").hasSize(plaintext.length + 16);
		assertThat(Bytes.contains(ciphertext, plaintext)).as("the ciphertext holds the plaintext").isFalse();
		assertThat(mongo.getCollection(SECRETS).countDocuments(new Document("_id", reference.id())))
				.as("the secret in the secrets collection of the installation").isZero();
	}

	@Test
	void storeEncryptsTheSecretWithTheDekOfTheTenantWhenTheOwnerIsTheCurrentTenant() {
		byte[] plaintext = bytes(VALUE);

		SecretReference reference = inTheTenant(() -> secrets.store(TENANT, plaintext.clone()));

		Document stored = tenantSecret(reference.id());
		var copy = new SecretDocument(stored.getString("_id"), stored.getString(TENANT_ID),
				stored.getInteger("dekVersion"), stored.get("iv", Binary.class).getData(),
				stored.get("ciphertext", Binary.class).getData(), null);
		byte[] tenantDek = wrapper.unwrap(rootKey, singleWrappedDekOf(TENANT));
		byte[] systemDek = wrapper.unwrap(rootKey, singleWrappedDekOf(TenantId.SYSTEM));
		assertThat(new SecretCipher().decrypt(tenantDek, copy)).as("the ciphertext decrypted with the DEK of the tenant")
				.isEqualTo(plaintext);
		assertThatExceptionOfType(SecretDecryptionException.class).as("the ciphertext decrypted with the system DEK")
				.isThrownBy(() -> new SecretCipher().decrypt(systemDek, copy));
	}

	@Test
	void storeUsesTheNewestDekAndReadUsesTheStoredVersionWhenTheTenantHasTwoVersions() {
		byte[] first = bytes("first-" + VALUE);
		byte[] second = bytes("second-" + VALUE);
		SecretReference firstReference = inTheTenant(() -> secrets.store(TENANT, first.clone()));
		byte[] version2 = new byte[32];
		new SecureRandom().nextBytes(version2);
		mongo.insert(wrapper.wrap(rootKey, TENANT, 2, version2, Instant.now()));

		SecretReference secondReference = inTheTenant(() -> secrets.store(TENANT, second.clone()));

		Document stored = tenantSecret(secondReference.id());
		assertThat(stored.getInteger("dekVersion")).as("the DEK version of the second secret").isEqualTo(2);
		var copy = new SecretDocument(stored.getString("_id"), stored.getString(TENANT_ID),
				stored.getInteger("dekVersion"), stored.get("iv", Binary.class).getData(),
				stored.get("ciphertext", Binary.class).getData(), null);
		assertThat(new SecretCipher().decrypt(version2, copy)).as("the second secret decrypted with DEK version 2")
				.isEqualTo(second);
		byte[] version1 = wrapper.unwrap(rootKey, wrappedDeksOf(TENANT).stream()
				.filter(wrapped -> wrapped.dekVersion() == 1).findFirst().orElseThrow());
		assertThatExceptionOfType(SecretDecryptionException.class).as("the second secret decrypted with DEK version 1")
				.isThrownBy(() -> new SecretCipher().decrypt(version1, copy));
		assertThat(tenantSecret(firstReference.id()).getInteger("dekVersion")).as("the DEK version of the first secret")
				.isEqualTo(1);
		assertThat(inTheTenant(() -> secrets.read(firstReference))).as("the first secret").isEqualTo(first);
		assertThat(inTheTenant(() -> secrets.read(secondReference))).as("the second secret").isEqualTo(second);
	}

	@Test
	void readGivesThePlaintextWhenTheSecretOfTheCurrentTenantIsStored() {
		SecretReference reference = inTheTenant(() -> secrets.store(TENANT, bytes(VALUE)));

		byte[] read = inTheTenant(() -> secrets.read(reference));

		assertThat(new String(read, StandardCharsets.UTF_8)).isEqualTo(VALUE);
	}

	@Test
	void deleteRemovesTheDocumentWhenTheSecretOfTheCurrentTenantIsStored() {
		SecretReference reference = inTheTenant(() -> secrets.store(TENANT, bytes(VALUE)));

		inTheTenant(() -> {
			secrets.delete(reference);
			return null;
		});

		assertThat(tenantSecret(reference.id())).as("the document in tenant_secrets").isNull();
	}

	@Test
	void deleteChangesNothingWhenTheSecretOfTheCurrentTenantDoesNotExist() {
		SecretReference kept = inTheTenant(() -> secrets.store(TENANT, bytes(VALUE)));

		inTheTenant(() -> {
			secrets.delete(new SecretReference(TENANT, "no-such-secret"));
			return null;
		});

		assertThat(mongo.getCollection(TENANT_SECRETS).countDocuments()).as("the documents in tenant_secrets")
				.isOne();
		assertThat(tenantSecret(kept.id())).as("the kept secret").isNotNull();
	}

	@Test
	void storeMakesTheDekOfTheTenantWhenItStoresTheFirstSecretOfTheTenant() {
		assertThat(wrappedDeksOf(TENANT)).as("the DEKs of the tenant before its first secret").isEmpty();

		inTheTenant(() -> secrets.store(TENANT, bytes(VALUE)));

		WrappedDek made = singleWrappedDekOf(TENANT);
		assertThat(made.dekVersion()).isEqualTo(1);
		byte[] tenantDek = wrapper.unwrap(rootKey, made);
		byte[] systemDek = wrapper.unwrap(rootKey, singleWrappedDekOf(TenantId.SYSTEM));
		assertThat(tenantDek).as("the DEK of the tenant").hasSize(32).isNotEqualTo(systemDek);

		inTheTenant(() -> secrets.store(TENANT, bytes("second-" + VALUE)));

		assertThat(wrappedDeksOf(TENANT)).as("the DEKs of the tenant after its second secret").singleElement()
				.extracting(WrappedDek::id).isEqualTo(made.id());
	}

	@Test
	void storeMakesOneDekOfTheTenantWhenTheFirstSecretsOfTheTenantComeAtTheSameTime() throws Exception {
		try (ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor()) {
			for (int round = 1; round <= PARALLEL_ROUNDS; round++) {
				removeTheDekAndTheSecretsOfTheTenant();
				var together = new CyclicBarrier(PARALLEL_STORES);
				List<String> values = new ArrayList<>();
				List<Future<SecretReference>> stores = new ArrayList<>();
				for (int store = 1; store <= PARALLEL_STORES; store++) {
					String value = VALUE + "-" + round + "-" + store;
					values.add(value);
					stores.add(threads.submit(() -> {
						together.await(10, TimeUnit.SECONDS);
						return inTheTenant(() -> secrets.store(TENANT, bytes(value)));
					}));
				}
				List<SecretReference> references = new ArrayList<>();
				for (Future<SecretReference> store : stores) {
					references.add(store.get(30, TimeUnit.SECONDS));
				}

				assertThat(wrappedDeksOf(TENANT)).as("round %d: the DEKs of the tenant", round).hasSize(1);
				for (int index = 0; index < PARALLEL_STORES; index++) {
					SecretReference reference = references.get(index);
					assertThat(new String(inTheTenant(() -> secrets.read(reference)), StandardCharsets.UTF_8))
							.as("round %d: the secret %d", round, index + 1).isEqualTo(values.get(index));
				}
			}
		}
	}

	@Test
	void storeThrowsNoCurrentTenantExceptionWhenNoTenantIsBound() {
		assertThatExceptionOfType(NoCurrentTenantException.class)
				.isThrownBy(() -> secrets.store(TENANT, bytes(VALUE)));

		assertThat(mongo.getCollection(TENANT_SECRETS).countDocuments()).as("the documents in tenant_secrets")
				.isZero();
		assertThat(mongo.getCollection(SECRETS).countDocuments(new Document(TENANT_ID, TENANT.value())))
				.as("the secrets of the tenant in the secrets collection").isZero();
		assertThat(wrappedDeksOf(TENANT)).as("the DEKs of the tenant").isEmpty();
	}

	@Test
	void storeThrowsIllegalArgumentExceptionWhenTheOwnerIsNotTheCurrentTenant() {
		TenantId other = TenantId.of("tenant-a");

		assertThatIllegalArgumentException().isThrownBy(() -> inTheTenant(() -> secrets.store(other, bytes(VALUE))))
				.withMessageContaining(other.value());

		assertThat(mongo.getCollection(TENANT_SECRETS).countDocuments()).as("the documents in tenant_secrets")
				.isZero();
		assertThat(mongo.getCollection(SECRETS).countDocuments(new Document(TENANT_ID, other.value())))
				.as("the secrets of the other owner in the secrets collection").isZero();
		assertThat(wrappedDeksOf(other)).as("the DEKs of the other owner").isEmpty();
		assertThat(wrappedDeksOf(TENANT)).as("the DEKs of the current tenant").isEmpty();
	}

	@Test
	void readThrowsIllegalArgumentExceptionWhenTheOwnerIsNotTheCurrentTenant() {
		TenantId other = TenantId.of("tenant-a");

		assertThatIllegalArgumentException()
				.isThrownBy(() -> inTheTenant(() -> secrets.read(new SecretReference(other, "a-secret-id"))))
				.withMessageContaining(other.value());
	}

	@Test
	void deleteThrowsIllegalArgumentExceptionWhenTheOwnerIsNotTheCurrentTenant() {
		TenantId other = TenantId.of("tenant-a");
		SecretReference kept = inTheTenant(() -> secrets.store(TENANT, bytes(VALUE)));

		assertThatIllegalArgumentException().isThrownBy(() -> inTheTenant(() -> {
			secrets.delete(new SecretReference(other, kept.id()));
			return null;
		})).withMessageContaining(other.value());

		assertThat(tenantSecret(kept.id())).as("the stored secret of the current tenant").isNotNull();
	}

	@Test
	void readThrowsIllegalStateExceptionWhenTheSecretOfTheCurrentTenantDoesNotExist() {
		inTheTenant(() -> secrets.store(TENANT, bytes(VALUE)));

		assertThatThrownBy(() -> inTheTenant(() -> secrets.read(new SecretReference(TENANT, "no-such-secret"))))
				.isExactlyInstanceOf(IllegalStateException.class);
	}

	@Test
	void readThrowsSecretDecryptionExceptionWhenATenantCiphertextIsCopiedToAnotherSecretId() {
		SecretReference original = inTheTenant(() -> secrets.store(TENANT, bytes(VALUE)));
		Document copy = new Document(tenantSecret(original.id()));
		copy.put("_id", "copied-secret");
		mongo.getCollection(TENANT_SECRETS).insertOne(copy);

		assertThatExceptionOfType(SecretDecryptionException.class)
				.isThrownBy(() -> inTheTenant(() -> secrets.read(new SecretReference(TENANT, "copied-secret"))));
	}

	private <T> T inTheTenant(Supplier<T> step) {
		return TenantTasks.call(tenantRunner, TENANT, step);
	}

	/** The stored document of the secret in {@code tenant_secrets}, read with the plain template, or {@code null}. */
	private Document tenantSecret(String id) {
		return mongo.getCollection(TENANT_SECRETS).find(new Document("_id", id)).first();
	}

	/** The wrapped DEKs of the owner in the {@code keys} collection, read with the plain template. */
	private List<WrappedDek> wrappedDeksOf(TenantId owner) {
		return mongo.find(Query.query(where(TENANT_ID).is(owner.value())), WrappedDek.class);
	}

	private WrappedDek singleWrappedDekOf(TenantId owner) {
		List<WrappedDek> found = wrappedDeksOf(owner);
		assertThat(found).as("the DEKs of %s", owner).hasSize(1);
		return found.getFirst();
	}

	private static byte[] bytes(String value) {
		return value.getBytes(StandardCharsets.UTF_8);
	}

}
