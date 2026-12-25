package io.opencelium.core.secrets.keys;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.Signature;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import javax.crypto.KeyAgreement;

import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import org.bson.ByteBuf;
import org.bson.RawBsonDocument;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Named;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.config.OpenCeliumProperties;
import io.opencelium.core.testsupport.Bytes;
import io.opencelium.core.testsupport.CoreStartup;
import io.opencelium.core.testsupport.LocalMongo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.springframework.data.mongodb.core.query.Criteria.where;

/**
 * Starts the real application, as {@code java -jar} would, and reads which key pairs of the job messages the start
 * stored in the database and put into memory. Each test starts from a new installation: no stored key and a new data
 * directory.
 */
@ExtendWith({OutputCaptureExtension.class, LocalMongo.Cleanup.class})
class JobMessageKeysLoaderTest {

	private static final String DATABASE = LocalMongo.databaseFor(JobMessageKeysLoaderTest.class);

	private static final String COLLECTION = "job_message_keys";

	/** Rounds of the 2 parallel loads: the more rounds, the more often the 2 inserts meet. */
	private static final int ROUNDS = 5;

	private static final byte[] MESSAGE = "a job message".getBytes(StandardCharsets.UTF_8);

	private static MongoClient client;

	private static MongoTemplate mongo;

	@TempDir
	Path dataDir;

	@BeforeAll
	static void connect() {
		client = MongoClients.create(LocalMongo.uri(DATABASE));
		mongo = new MongoTemplate(client, DATABASE);
	}

	@AfterAll
	static void closeClient() {
		client.close();
	}

	@BeforeEach
	void startAsANewInstallation() {
		LocalMongo.dropKeyCollections(JobMessageKeysLoaderTest.class);
	}

	@Test
	void startStoresOneKeyPairForEachPurposeWhenTheDatabaseIsEmpty() {
		try (ConfigurableApplicationContext context = start()) {
			List<EncryptedJobMessageKey> stored = storedKeyPairs();
			assertThat(stored).extracting(EncryptedJobMessageKey::purpose)
					.containsExactlyInAnyOrder(JobMessageKeyPurpose.ENGINE, JobMessageKeyPurpose.SIGNATURE);
			assertThat(stored).extracting(EncryptedJobMessageKey::version).containsOnly(1);

			byte[] systemDek = systemDek(context);
			for (EncryptedJobMessageKey document : stored) {
				JobMessageKeyPair decrypted = new JobMessageKeyCipher().decrypt(systemDek, document);
				JobMessageKeyPair inMemory = inMemory(context, document.purpose());
				assertThat(Bytes.of(decrypted.privateKey())).as("private key of %s", document.purpose())
						.isEqualTo(Bytes.of(inMemory.privateKey()));
				assertThat(decrypted.publicKey()).as("public key of %s", document.purpose())
						.isEqualTo(inMemory.publicKey());
			}
		}
	}

	@Test
	void startStoresTheKeyPairsInTheSystemDatabaseWhenTheModeIsCloud() {
		String masterKey = Base64.getEncoder().encodeToString(randomKey());

		CoreStartup.run(Map.of(RootKeyResolver.ENV_VARIABLE, masterKey), dataDir,
				CoreStartup.mongoUri(LocalMongo.uri(DATABASE)),
				CoreStartup.arg(OpenCeliumProperties.DEPLOYMENT_MODE, "cloud")).close();

		assertThat(storedKeyPairs()).extracting(EncryptedJobMessageKey::purpose)
				.containsExactlyInAnyOrder(JobMessageKeyPurpose.ENGINE, JobMessageKeyPurpose.SIGNATURE);
	}

	/** The 2 sides of X25519 get the same secret only when the private key and the public key are 1 pair. */
	@Test
	void keyPairAgreesOnASecretWithX25519WhenThePurposeIsEngine() throws GeneralSecurityException {
		KeyPair other = KeyPairGenerator.getInstance("X25519").generateKeyPair();
		try (ConfigurableApplicationContext context = start()) {
			JobMessageKeyPair engine = inMemory(context, JobMessageKeyPurpose.ENGINE);

			assertThat(sharedSecret(engine.privateKey(), other.getPublic()))
					.isEqualTo(sharedSecret(other.getPrivate(), engine.publicKey()));
		}
	}

	@Test
	void keyPairSignsWithEd25519WhenThePurposeIsSignature() throws GeneralSecurityException {
		try (ConfigurableApplicationContext context = start()) {
			JobMessageKeyPair signature = inMemory(context, JobMessageKeyPurpose.SIGNATURE);
			Signature signer = Signature.getInstance("Ed25519");
			signer.initSign(signature.privateKey());
			signer.update(MESSAGE);
			byte[] signed = signer.sign();

			Signature verifier = Signature.getInstance("Ed25519");
			verifier.initVerify(signature.publicKey());
			verifier.update(MESSAGE);
			assertThat(verifier.verify(signed)).isTrue();
		}
	}

	@Test
	void startStoresNoPrivateKeyInPlaintextWhenItGeneratesTheKeyPairs() {
		try (ConfigurableApplicationContext context = start()) {
			List<byte[]> documents = storedBytes();
			assertThat(documents).hasSize(2);

			for (JobMessageKeyPurpose purpose : JobMessageKeyPurpose.values()) {
				PrivateKey privateKey = inMemory(context, purpose).privateKey();
				for (byte[] document : documents) {
					assertThat(Bytes.contains(document, Bytes.of(privateKey))).as("bytes of the key of %s", purpose)
							.isFalse();
					assertThat(new String(document, StandardCharsets.ISO_8859_1)).as("text of the key of %s", purpose)
							.doesNotContain(textForms(privateKey));
				}
			}
		}
	}

	@Test
	void startWritesNoPrivateKeyToTheLogWhenItGeneratesAndReadsTheKeyPairs(CapturedOutput output) {
		List<String> privateKeys = new ArrayList<>();
		try (ConfigurableApplicationContext context = start("--logging.level.io.opencelium=TRACE")) {
			for (JobMessageKeyPurpose purpose : JobMessageKeyPurpose.values()) {
				privateKeys.addAll(List.of(textForms(inMemory(context, purpose).privateKey())));
			}
		}
		start("--logging.level.io.opencelium=TRACE").close();

		assertThat(output.toString()).doesNotContain(privateKeys);
	}

	@Test
	void startWritesOneLogLineForTheNewKeyPairsWhenTheDatabaseIsEmpty(CapturedOutput output) {
		start().close();
		int firstStartEnd = output.toString().length();
		assertThat(linesOfNewKeyPairs(output.toString())).hasSize(1);

		start().close();

		assertThat(linesOfNewKeyPairs(output.toString().substring(firstStartEnd))).isEmpty();
	}

	@Test
	void startReadsTheStoredKeyPairsWhenCoreStartsAgain() {
		List<String> firstIds;
		List<byte[]> firstKeys;
		try (ConfigurableApplicationContext context = start()) {
			firstIds = storedIds();
			assertThat(firstIds).hasSize(2);
			firstKeys = privateKeysInMemory(context);
		}

		try (ConfigurableApplicationContext context = start()) {
			assertThat(storedIds()).containsExactlyInAnyOrderElementsOf(firstIds);
			assertThat(privateKeysInMemory(context)).containsExactlyElementsOf(firstKeys);
		}
	}

	/** Core can stop between the 2 inserts, so a later start can find 1 key pair of the 2. */
	@ParameterizedTest
	@EnumSource
	void startGeneratesOnlyTheMissingKeyPairWhenTheOtherIsStored(JobMessageKeyPurpose missing) {
		start().close();
		assertThat(storedKeyPairs()).hasSize(2);
		mongo.remove(ofPurpose(missing), EncryptedJobMessageKey.class);
		String keptId = storedKeyPairs().getFirst().id();

		start().close();

		assertThat(storedKeyPairs()).extracting(EncryptedJobMessageKey::purpose)
				.containsExactlyInAnyOrder(JobMessageKeyPurpose.ENGINE, JobMessageKeyPurpose.SIGNATURE);
		assertThat(storedIds()).contains(keptId);
	}

	@Test
	void startPutsTheNewestKeyPairIntoMemoryWhenTwoVersionsAreStored() {
		byte[] systemDek;
		try (ConfigurableApplicationContext context = start()) {
			assertThat(storedKeyPairs()).hasSize(2);
			systemDek = systemDek(context);
		}
		JobMessageKeyPair newest = JobMessageKeyPair.generate(JobMessageKeyPurpose.ENGINE, 2);
		mongo.insert(new JobMessageKeyCipher().encrypt(systemDek, newest, Instant.now()));
		assertThat(storedKeyPairs()).extracting(EncryptedJobMessageKey::version).containsExactlyInAnyOrder(1, 1, 2);
		List<String> storedIds = storedIds();

		try (ConfigurableApplicationContext context = start()) {
			JobMessageKeyPair inMemory = inMemory(context, JobMessageKeyPurpose.ENGINE);
			assertThat(Bytes.of(inMemory.privateKey())).isEqualTo(Bytes.of(newest.privateKey()));
			assertThat(inMemory.publicKey()).isEqualTo(newest.publicKey());
			assertThat(storedIds()).containsExactlyInAnyOrderElementsOf(storedIds);
		}
	}

	@Test
	void loadGivesTheSameKeyPairsWhenTwoThreadsStartOnAnEmptyDatabase() throws Exception {
		try (ConfigurableApplicationContext context = start();
				ExecutorService executor = Executors.newFixedThreadPool(2)) {
			JobMessageKeysLoader loader = context.getBean(JobMessageKeysLoader.class);
			for (int round = 1; round <= ROUNDS; round++) {
				mongo.remove(new Query(), EncryptedJobMessageKey.class);
				var barrier = new CyclicBarrier(2);
				Callable<List<byte[]>> load = () -> {
					barrier.await(10, TimeUnit.SECONDS);
					Map<JobMessageKeyPurpose, JobMessageKeyPair> loaded = loader.load();
					try {
						return Stream.of(JobMessageKeyPurpose.values())
								.map(purpose -> Bytes.of(loaded.get(purpose).privateKey())).toList();
					}
					finally {
						loaded.values().forEach(JobMessageKeyPair::close);
					}
				};

				Future<List<byte[]>> first = executor.submit(load);
				Future<List<byte[]>> second = executor.submit(load);

				assertThat(first.get(10, TimeUnit.SECONDS)).as("round %d", round)
						.containsExactlyElementsOf(second.get(10, TimeUnit.SECONDS));
				assertThat(storedKeyPairs()).as("round %d", round).hasSize(2);
			}
		}
	}

	@ParameterizedTest
	@EnumSource
	void startStopsWithAMessageWhenAPrivateKeyDoesNotDecrypt(JobMessageKeyPurpose purpose, CapturedOutput output) {
		start().close();
		List<String> storedIds = storedIds();
		assertThat(storedIds).hasSize(2);
		byte[] ciphertext = mongo.findOne(ofPurpose(purpose), EncryptedJobMessageKey.class).ciphertext();
		ciphertext[0] ^= 1;
		change(purpose, Update.update("ciphertext", ciphertext));
		int firstStartEnd = output.toString().length();

		assertThatExceptionOfType(KeyStartupException.class).isThrownBy(this::start);

		assertThat(output.toString().substring(firstStartEnd)).contains("APPLICATION FAILED TO START")
				.contains("does not decrypt").contains("'" + COLLECTION + "'");
		assertThat(storedIds()).containsExactlyInAnyOrderElementsOf(storedIds);
	}

	/** The public key is readable in the database, so a person with write access can replace it without the data key. */
	@Test
	void startStopsWithAMessageWhenAPublicKeyIsReplaced(CapturedOutput output) {
		start().close();
		List<String> storedIds = storedIds();
		assertThat(storedIds).hasSize(2);
		JobMessageKeyPair other = JobMessageKeyPair.generate(JobMessageKeyPurpose.SIGNATURE, 1);
		byte[] otherPublicKey = new JobMessageKeyCipher().encrypt(randomKey(), other, Instant.now()).publicKey();
		change(JobMessageKeyPurpose.SIGNATURE, Update.update("publicKey", otherPublicKey));
		int firstStartEnd = output.toString().length();

		assertThatExceptionOfType(KeyStartupException.class).isThrownBy(this::start);

		assertThat(output.toString().substring(firstStartEnd)).contains("APPLICATION FAILED TO START")
				.contains("does not decrypt").contains("'" + COLLECTION + "'");
		assertThat(storedIds()).containsExactlyInAnyOrderElementsOf(storedIds);
	}

	/** Spring Data writes the bytes of a document that it cannot read as hexadecimal numbers. */
	@ParameterizedTest
	@MethodSource("damages")
	void startStopsWithoutTheCiphertextInTheLogWhenAStoredKeyPairIsDamaged(Update damage, CapturedOutput output) {
		start().close();
		List<String> storedIds = storedIds();
		assertThat(storedIds).hasSize(2);
		String ciphertext = HexFormat.of().formatHex(
				mongo.findOne(ofPurpose(JobMessageKeyPurpose.ENGINE), EncryptedJobMessageKey.class).ciphertext());
		change(JobMessageKeyPurpose.ENGINE, damage);
		List<byte[]> damaged = storedBytes();
		int firstStartEnd = output.toString().length();

		assertThatExceptionOfType(KeyStartupException.class).isThrownBy(this::start);

		assertThat(output.toString().substring(firstStartEnd)).contains("APPLICATION FAILED TO START")
				.contains("is damaged").contains("'" + COLLECTION + "'").doesNotContain(ciphertext);
		assertThat(storedBytes()).hasSize(2).containsExactlyInAnyOrderElementsOf(damaged);
	}

	/** A loader that reads by the purpose finds no document of the last 2 damages, and must not make a new key pair. */
	static Stream<Named<Update>> damages() {
		return Stream.of(Named.of("no ciphertext", new Update().unset("ciphertext")),
				Named.of("an iv of 3 bytes", Update.update("iv", new byte[3])),
				Named.of("no version", new Update().unset("version")),
				Named.of("no purpose", new Update().unset("purpose")),
				Named.of("an unknown purpose", Update.update("purpose", "UNKNOWN")));
	}

	@ParameterizedTest
	@EnumSource
	void stopMakesThePrivateKeyUnusableWhenCoreStops(JobMessageKeyPurpose purpose) {
		JobMessageKeyPair keyPair;
		try (ConfigurableApplicationContext context = start()) {
			keyPair = inMemory(context, purpose);
			assertThat(Bytes.of(keyPair.privateKey())).hasSize(32);
		}

		assertThatIllegalStateException().isThrownBy(keyPair::privateKey).withMessageContaining("closed");
	}

	private ConfigurableApplicationContext start(String... args) {
		String[] all = Arrays.copyOf(args, args.length + 1);
		all[args.length] = CoreStartup.mongoUri(LocalMongo.uri(DATABASE));
		return CoreStartup.run(Map.of(), dataDir, all);
	}

	/** The key pair that the start put into memory. */
	private static JobMessageKeyPair inMemory(ConfigurableApplicationContext context, JobMessageKeyPurpose purpose) {
		return context.getBean(JobMessageKeysLoader.class).keyPair(purpose);
	}

	private static List<byte[]> privateKeysInMemory(ConfigurableApplicationContext context) {
		return Stream.of(JobMessageKeyPurpose.values())
				.map(purpose -> Bytes.of(inMemory(context, purpose).privateKey())).toList();
	}

	private static byte[] systemDek(ConfigurableApplicationContext context) {
		WrappedDek wrapped = mongo.findOne(Query.query(where("tenantId").is(TenantId.SYSTEM.value())),
				WrappedDek.class);
		return new DekWrapper().unwrap(context.getBean(RootKey.class), wrapped);
	}

	private static List<EncryptedJobMessageKey> storedKeyPairs() {
		return mongo.findAll(EncryptedJobMessageKey.class);
	}

	private static List<String> storedIds() {
		return storedKeyPairs().stream().map(EncryptedJobMessageKey::id).toList();
	}

	/** Each document of the collection as MongoDB stores it, with each field that it has. */
	private static List<byte[]> storedBytes() {
		List<byte[]> documents = new ArrayList<>();
		for (RawBsonDocument document : client.getDatabase(DATABASE).getCollection(COLLECTION, RawBsonDocument.class)
				.find()) {
			ByteBuf buffer = document.getByteBuffer();
			byte[] bytes = new byte[buffer.remaining()];
			buffer.get(bytes);
			documents.add(bytes);
		}
		return documents;
	}

	private static Query ofPurpose(JobMessageKeyPurpose purpose) {
		return Query.query(where("purpose").is(purpose));
	}

	/** Changes the stored document itself, so that it can also get a value that the stored type cannot have. */
	private static void change(JobMessageKeyPurpose purpose, Update update) {
		assertThat(mongo.updateFirst(ofPurpose(purpose), update, COLLECTION).getModifiedCount()).isEqualTo(1);
	}

	private static List<String> linesOfNewKeyPairs(String output) {
		return output.lines().filter(line -> line.contains("Generated") && line.contains("job messages")).toList();
	}

	/** The private key as hexadecimal numbers, as decimal numbers and as Base64, alone and in its key format. */
	private static String[] textForms(PrivateKey key) {
		byte[] bytes = Bytes.of(key);
		String decimalNumbers = Arrays.toString(bytes);
		return new String[] { HexFormat.of().formatHex(bytes),
				decimalNumbers.substring(1, decimalNumbers.length() - 1), Base64.getEncoder().encodeToString(bytes),
				Base64.getEncoder().encodeToString(key.getEncoded()) };
	}

	private static byte[] randomKey() {
		byte[] key = new byte[32];
		new SecureRandom().nextBytes(key);
		return key;
	}

	private static byte[] sharedSecret(PrivateKey privateKey, PublicKey publicKey) throws GeneralSecurityException {
		KeyAgreement agreement = KeyAgreement.getInstance("X25519");
		agreement.init(privateKey);
		agreement.doPhase(publicKey, true);
		return agreement.generateSecret();
	}

}
