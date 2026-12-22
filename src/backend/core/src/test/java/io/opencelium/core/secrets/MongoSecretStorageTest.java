package io.opencelium.core.secrets;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.HexFormat;

import org.bson.Document;
import org.bson.types.Binary;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.mapping.MappingException;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import io.opencelium.common.secret.SecretProvider;
import io.opencelium.common.secret.SecretReference;
import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.secrets.keys.DekAccess;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.Bytes;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.TenantTasks;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.util.Throwables.getStackTrace;

/**
 * The secret storage keeps a secret of the installation as 1 ciphertext in the {@code secrets} collection, gives the
 * value back only through the provider, and deletes it. A secret of a tenant goes to the {@code tenant_secrets}
 * collection instead: the owner of the secret selects its collection. The read of a stored secret that lacks a field
 * stops with an exception that holds no byte of the ciphertext, because a log line can show the exception.
 */
@MongoIntegrationTest
class MongoSecretStorageTest {

	private static final String VALUE = "s3cret-value";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, MongoSecretStorageTest.class, () -> dataDir);
	}

	@Autowired
	SecretProvider secrets;

	@Autowired
	MongoTemplate mongo;

	@Autowired
	DekAccess dekAccess;

	@Autowired
	TenantRunner tenantRunner;

	@Test
	void storeKeepsOnlyTheCiphertextWhenItStoresASecret() {
		byte[] plaintext = VALUE.getBytes(StandardCharsets.UTF_8);

		SecretReference reference = secrets.store(TenantId.SYSTEM, plaintext.clone());

		assertThat(reference.owner()).isEqualTo(TenantId.SYSTEM);
		Document stored = mongo.getCollection("secrets").find(new Document("_id", reference.id())).first();
		assertThat(stored).isNotNull();
		assertThat(stored.getString("tenantId")).isEqualTo("system");
		assertThat(stored.getInteger("dekVersion")).isEqualTo(1);
		assertThat(stored.get("iv", Binary.class).getData()).hasSize(12);
		byte[] ciphertext = stored.get("ciphertext", Binary.class).getData();
		assertThat(ciphertext).as("the encrypted value and the 16-byte GCM tag").hasSize(plaintext.length + 16);
		assertThat(Bytes.contains(ciphertext, plaintext)).as("the ciphertext holds the plaintext").isFalse();
		SecretDocument document = mongo.findById(reference.id(), SecretDocument.class);
		byte[] decrypted = dekAccess.use(TenantId.SYSTEM, document.dekVersion(),
				(version, dek) -> new SecretCipher().decrypt(dek, document));
		assertThat(decrypted).as("the ciphertext decrypted with the system DEK").isEqualTo(plaintext);
	}

	@Test
	void readGivesThePlaintextWhenTheSecretIsStored() {
		SecretReference reference = secrets.store(TenantId.SYSTEM, VALUE.getBytes(StandardCharsets.UTF_8));

		assertThat(new String(secrets.read(reference), StandardCharsets.UTF_8)).isEqualTo(VALUE);
	}

	/** Spring Data writes the bytes of a document that it cannot read as hexadecimal numbers. */
	@Test
	void readStopsWithoutTheCiphertextInTheExceptionWhenTheStoredSecretLacksAField() {
		SecretReference reference = secrets.store(TenantId.SYSTEM, VALUE.getBytes(StandardCharsets.UTF_8));
		var stored = new Document("_id", reference.id());
		byte[] ciphertext = mongo.getCollection("secrets").find(stored).first().get("ciphertext", Binary.class).getData();
		mongo.getCollection("secrets").updateOne(stored, new Document("$unset", new Document("dekVersion", 1)));

		assertThatExceptionOfType(MappingException.class).isThrownBy(() -> secrets.read(reference))
			.withMessageContaining("SecretDocument")
			.withNoCause()
			.satisfies(failure -> assertThat(getStackTrace(failure))
				.doesNotContain(HexFormat.of().formatHex(ciphertext)));
	}

	@Test
	void deleteRemovesTheDocumentWhenTheSecretIsStored() {
		SecretReference reference = secrets.store(TenantId.SYSTEM, VALUE.getBytes(StandardCharsets.UTF_8));

		secrets.delete(reference);

		assertThat(mongo.getCollection("secrets").countDocuments(new Document("_id", reference.id()))).isZero();
	}

	@Test
	void deleteChangesNothingWhenTheSecretDoesNotExist() {
		SecretReference kept = secrets.store(TenantId.SYSTEM, VALUE.getBytes(StandardCharsets.UTF_8));

		secrets.delete(new SecretReference(TenantId.SYSTEM, "no-such-secret"));

		assertThat(mongo.getCollection("secrets").countDocuments(new Document("_id", kept.id()))).isOne();
	}

	@Test
	void storeKeepsEachSecretInTheCollectionOfItsOwnerWhenATenantIsBound() {
		SecretReference installation = TenantTasks.call(tenantRunner, TenantId.SELF_HOST,
				() -> secrets.store(TenantId.SYSTEM, VALUE.getBytes(StandardCharsets.UTF_8)));
		SecretReference tenant = TenantTasks.call(tenantRunner, TenantId.SELF_HOST,
				() -> secrets.store(TenantId.SELF_HOST, VALUE.getBytes(StandardCharsets.UTF_8)));

		assertThat(countIn("secrets", installation)).as("the secret of the installation in secrets").isOne();
		assertThat(countIn("tenant_secrets", installation)).as("the secret of the installation in tenant_secrets")
				.isZero();
		assertThat(countIn("tenant_secrets", tenant)).as("the secret of the tenant in tenant_secrets").isOne();
		assertThat(countIn("secrets", tenant)).as("the secret of the tenant in secrets").isZero();
	}

	private long countIn(String collection, SecretReference reference) {
		return mongo.getCollection(collection).countDocuments(new Document("_id", reference.id()));
	}

}
