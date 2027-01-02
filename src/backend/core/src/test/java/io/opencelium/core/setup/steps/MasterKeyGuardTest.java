package io.opencelium.core.setup.steps;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.data.mongodb.core.MongoTemplate;

import com.mongodb.ConnectionString;
import com.mongodb.MongoClientSettings;
import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import com.mongodb.client.MongoCollection;

import io.opencelium.core.config.mongo.MongoConnection;
import io.opencelium.core.config.mongo.MongoStartupPing;
import io.opencelium.core.config.mongo.StaticMongoConnectionResolver;
import io.opencelium.core.secrets.keys.KeyStartupException;
import io.opencelium.core.secrets.keys.RootKeyResolver;
import io.opencelium.core.secrets.keys.StoredDataKeys;
import io.opencelium.core.secrets.keys.WrappedDek;
import io.opencelium.core.secrets.keys.WrappedDekFixture;
import io.opencelium.core.secrets.keys.WrappedDekProbe;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.startup.setup.exit.SetupFailedException;
import io.opencelium.startup.setup.values.EnvironmentSnapshot;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

/** Reads the database with the plain driver and no Spring context, because the guard runs before Spring starts. */
@ExtendWith(LocalMongo.Cleanup.class)
class MasterKeyGuardTest {

	private static final String URI = LocalMongo.uriFor(MasterKeyGuardTest.class);

	private static final MongoConnection CONNECTION = StaticMongoConnectionResolver.parseUri(URI);

	private static final Instant NOW = Instant.parse("2026-12-29T12:00:00Z");

	@TempDir
	Path dataDir;

	private final Map<String, String> environment = new HashMap<>();

	@BeforeEach
	void emptyKeysCollection() {
		try (MongoClient client = client()) {
			keys(client).drop();
		}
	}

	@Test
	void runStopsWithRestoreOrResetWhenDekExistsAndNoKeyResolves() throws Exception {
		storeDataKey(keyFile("lost.key"), NOW);

		SetupFailedException ex = assertThatExceptionOfType(SetupFailedException.class)
				.isThrownBy(() -> guard().run(CONNECTION, dataDir, snapshot())).actual();

		assertThat(ex.getMessage()).startsWith(KeyStartupException.RESTORE_OR_RESET)
				.contains(RootKeyResolver.ENV_VARIABLE, dataDir.resolve("master.key").toString());
		assertThat(ex.lines()).hasSize(3).startsWith(KeyStartupException.RESTORE_OR_RESET, "");
		assertThat(ex.exitCode()).isEqualTo(1);
		assertThat(dataDir.resolve("master.key")).doesNotExist();
	}

	@Test
	void runReportsDataKeysWhenDekExistsAndKeyResolves() throws Exception {
		storeDataKey(keyFile("master.key"), NOW);

		assertThat(guard().run(CONNECTION, dataDir, snapshot())).isTrue();
	}

	@Test
	void runReportsDataKeysWhenDekExistsAndTheVariableHoldsTheKey() throws Exception {
		Path original = keyFile("original.key");
		storeDataKey(original, NOW);
		environment.put(RootKeyResolver.ENV_VARIABLE, Files.readString(original));

		assertThat(guard().run(CONNECTION, dataDir, snapshot())).isTrue();
	}

	@Test
	void runReportsNoDataKeysWhenNoDekExists() {
		assertThat(guard().run(CONNECTION, dataDir, snapshot())).isFalse();
		assertThat(dataDir.resolve("master.key")).doesNotExist();
	}

	@Test
	void runProbesTheKeyFileOfTheEnvironmentWhenTheKeyFileVariableIsSet() throws Exception {
		// Not master.key of the data directory: only the variable names this file.
		Path keyFile = keyFile("elsewhere.key");
		storeDataKey(keyFile, NOW);
		environment.put("OPENCELIUM_MASTERKEYFILE", keyFile.toString());

		// The start reads the key file of the variable, so the encrypted data keys have their master key.
		assertThat(guard().run(CONNECTION, dataDir, snapshot())).isTrue();
		assertThat(dataDir.resolve("master.key")).doesNotExist();
	}

	@Test
	void runStopsWithRestoreOrResetWhenTheKeyOfTheDataDirectoryCannotDecryptTheDataKey() throws Exception {
		storeDataKey(keyFile("original.key"), NOW);
		Path leftover = keyFile("master.key");
		String key = Files.readString(leftover);

		assertStopsForAnotherMasterKey("The master key in " + leftover, key);

		assertThat(leftover).content().isEqualTo(key);
	}

	@Test
	void runStopsWithRestoreOrResetWhenTheKeyOfTheVariableCannotDecryptTheDataKey() throws Exception {
		storeDataKey(keyFile("original.key"), NOW);
		String key = randomKey();
		environment.put(RootKeyResolver.ENV_VARIABLE, key);

		assertStopsForAnotherMasterKey("The master key in the variable OC_MASTER_KEY", key);
	}

	@Test
	void runStopsWithRestoreOrResetWhenTheKeyFileOfTheVariableCannotDecryptTheDataKey() throws Exception {
		storeDataKey(keyFile("original.key"), NOW);
		Path other = keyFile("other.key");
		environment.put("OPENCELIUM_MASTERKEYFILE", other.toString());

		assertStopsForAnotherMasterKey("The master key in " + other + " (from OPENCELIUM_MASTERKEYFILE)",
				Files.readString(other));
	}

	@Test
	void runTakesTheKeyFileOfTheVariableWhenTheDataDirectoryHoldsAnotherKey() throws Exception {
		keyFile("master.key");
		Path original = keyFile("original.key");
		storeDataKey(original, NOW);
		environment.put("OPENCELIUM_MASTERKEYFILE", original.toString());

		assertThat(guard().run(CONNECTION, dataDir, snapshot())).isTrue();
	}

	@Test
	void runNamesTheDatabaseThatItReadWhenTheUriNamesAnother() throws Exception {
		keyFile("master.key");
		var connection = new MongoConnection(new ConnectionString("mongodb://db.example/admin"), "oc_prod");

		for (StoredDataKeys refused : List.of(StoredDataKeys.NO_MASTER_KEY, StoredDataKeys.OTHER_MASTER_KEY,
				StoredDataKeys.DAMAGED)) {
			var guard = new MasterKeyGuard(any -> Optional.empty(), (any, masterKey) -> refused);

			assertThatExceptionOfType(SetupFailedException.class)
					.isThrownBy(() -> guard.run(connection, dataDir, snapshot()))
					.withMessageContaining("database 'oc_prod' of MongoDB at mongodb://db.example/admin");
		}
	}

	@Test
	void runTriesTheOldestDataKeyAsTheStartDoes() throws Exception {
		storeDataKey(keyFile("other.key"), NOW);
		storeDataKey(keyFile("master.key"), NOW.minusSeconds(60));

		assertThat(guard().run(CONNECTION, dataDir, snapshot())).isTrue();
	}

	@Test
	void runStopsWhenTheDataKeyIsDamaged() throws Exception {
		keyFile("master.key");
		var withoutFields = new Document("tenantId", "self-host-tenant");
		var withAShortIv = new Document("tenantId", "self-host-tenant").append("rootKeyId", "k-01")
				.append("dekVersion", 1).append("iv", new byte[3]).append("ciphertext", new byte[48]);
		var withADocumentAsDate = new Document(withAShortIv).append("createdAt", new Document("$date", "s3cret"));

		for (Document damaged : List.of(withoutFields, withAShortIv, withADocumentAsDate)) {
			emptyKeysCollection();
			insert(damaged);

			assertThatExceptionOfType(SetupFailedException.class)
					.isThrownBy(() -> guard().run(CONNECTION, dataDir, snapshot()))
					.withMessageContaining("is damaged").withMessageContaining("Restore the collection 'keys'")
					.withMessageNotContaining("s3cret");
		}
	}

	@Test
	void keyFileProblemRefusesOnlyAKeyFileThatCannotDecryptTheDataKey() throws Exception {
		Path original = keyFile("original.key");
		Path other = keyFile("other.key");
		assertThat(guard().keyFileProblem(CONNECTION, other)).isEmpty();
		storeDataKey(original, NOW);

		assertThat(guard().keyFileProblem(CONNECTION, original)).isEmpty();
		assertThat(guard().keyFileProblem(CONNECTION, other)).hasValueSatisfying(problem -> assertThat(problem)
				.contains(other.toString(), "cannot decrypt the data keys"));
	}

	@Test
	void runStopsWithTheProblemWhenTheVariableIsNotAMasterKey() {
		environment.put(RootKeyResolver.ENV_VARIABLE, "not*a*key");

		SetupFailedException ex = assertThatExceptionOfType(SetupFailedException.class)
				.isThrownBy(() -> guard().run(CONNECTION, dataDir, snapshot())).actual();

		assertThat(ex.getMessage()).contains("OC_MASTER_KEY is not valid base64").doesNotContain("not*a*key");
		assertThat(ex.exitCode()).isEqualTo(1);
	}

	@Test
	void runStopsNamingTheServerWhenNoDatabaseAnswers() {
		var guard = new MasterKeyGuard(connection -> Optional.of("connection refused"),
				(connection, masterKey) -> StoredDataKeys.NONE);

		SetupFailedException ex = assertThatExceptionOfType(SetupFailedException.class)
				.isThrownBy(() -> guard.run(StaticMongoConnectionResolver.parseUri(
						"mongodb://oc:s3cret@localhost:1/opencelium"), dataDir, snapshot())).actual();

		assertThat(ex.getMessage()).contains("mongodb://oc:****@localhost:1/opencelium", "connection refused")
				.doesNotContain("s3cret");
		assertThat(ex.exitCode()).isEqualTo(1);
	}

	private MasterKeyGuard guard() {
		return new MasterKeyGuard(new MongoStartupPing()::check, WrappedDekProbe::check);
	}

	/** The environment variables of the setup, as the launcher reads them 1 time. */
	private EnvironmentSnapshot snapshot() {
		return new EnvironmentSnapshot(environment);
	}

	private void assertStopsForAnotherMasterKey(String source, String key) {
		SetupFailedException ex = assertThatExceptionOfType(SetupFailedException.class)
				.isThrownBy(() -> guard().run(CONNECTION, dataDir, snapshot())).actual();

		assertThat(ex.lines()).hasSize(3).startsWith(KeyStartupException.RESTORE_OR_RESET, "");
		assertThat(ex.lines().getLast()).startsWith(source + " cannot decrypt the data keys")
				.contains(CONNECTION.redacted(), "only 1 variable", "OC_MASTER_KEY", "OPENCELIUM_MASTERKEYFILE")
				.doesNotContain(key);
		assertThat(ex.exitCode()).isEqualTo(1);
	}

	private Path keyFile(String name) throws IOException {
		return Files.writeString(dataDir.resolve(name), randomKey());
	}

	private static void storeDataKey(Path keyFile, Instant createdAt) {
		try (MongoClient client = client()) {
			new MongoTemplate(client, LocalMongo.databaseFor(MasterKeyGuardTest.class))
					.insert(WrappedDekFixture.wrappedWith(keyFile, createdAt));
		}
	}

	private static void insert(Document dataKey) {
		try (MongoClient client = client()) {
			keys(client).insertOne(dataKey);
		}
	}

	/** Gives up after 5 s when the server is gone, as the setup ping does. */
	private static MongoClient client() {
		return MongoClients.create(MongoClientSettings.builder().applyConnectionString(new ConnectionString(URI))
				.applyToClusterSettings(cluster -> cluster.serverSelectionTimeout(5, TimeUnit.SECONDS)).build());
	}

	private static MongoCollection<Document> keys(MongoClient client) {
		return client.getDatabase(LocalMongo.databaseFor(MasterKeyGuardTest.class)).getCollection(WrappedDek.COLLECTION);
	}

	private static String randomKey() {
		byte[] key = new byte[32];
		new SecureRandom().nextBytes(key);
		return Base64.getEncoder().encodeToString(key);
	}

}
