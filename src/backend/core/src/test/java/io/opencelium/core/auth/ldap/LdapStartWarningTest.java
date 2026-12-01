package io.opencelium.core.auth.ldap;

import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.model.ReplaceOptions;
import org.bson.Document;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ConfigurableApplicationContext;

import io.opencelium.core.testsupport.CoreStartup;
import io.opencelium.core.testsupport.LocalMongo;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * While the stored LDAP configuration has a server URL with {@code ldap}, each start of core writes 1 warning to the
 * application log, as {@code java -jar} prints it. A start with only {@code ldaps} server URLs writes no warning. The
 * starts of a class share 1 database and 1 master key, as the starts of 1 installation do; each case stores the LDAP
 * configuration in the settings document before a start.
 */
@ExtendWith({OutputCaptureExtension.class, LocalMongo.Cleanup.class})
class LdapStartWarningTest {

	private static final String DATABASE = LocalMongo.databaseFor(LdapStartWarningTest.class);

	/** The starts of this class share 1 database, and with it the key canary: each start gets the same master key. */
	private static final String MASTER_KEY = randomKey();

	private static final String LDAP_URL = "ldap://dir1.example.com:389";

	private static final String LDAPS_URL = "ldaps://dir1.example.com:636";

	private static final String SECOND_LDAPS_URL = "ldaps://dir2.example.com:636";

	private static MongoClient client;

	@TempDir
	Path dataDir;

	@BeforeAll
	static void connect() {
		client = MongoClients.create(LocalMongo.uri(DATABASE));
	}

	@AfterAll
	static void closeClient() {
		client.close();
	}

	@BeforeEach
	void removeTheSettingsOfAnotherTest() {
		settings().deleteMany(new Document());
	}

	@Test
	void startWritesTheWarningToTheApplicationLogAtEachStartWhenTheStoredServerUrlHasLdap(CapturedOutput output) {
		storeTheLdapConfiguration(List.of(LDAP_URL), true);

		start().close();
		assertThat(warningLines(output)).as("the warnings after the first start").hasSize(1);
		start().close();

		assertThat(warningLines(output)).as("the warnings after the second start").hasSize(2)
			.allSatisfy(line -> assertThat(line).contains(" WARN "));
	}

	@Test
	void startWritesNoWarningWhenTheStoredServerUrlsHaveLdaps(CapturedOutput output) {
		storeTheLdapConfiguration(List.of(LDAP_URL), true);
		start().close();
		// A start with an ldap server URL writes the warning; else the count at the end would also hold for a start
		// that never writes it.
		assertThat(warningLines(output)).as("the warnings of the start with an ldap server URL").hasSize(1);
		storeTheLdapConfiguration(List.of(LDAPS_URL, SECOND_LDAPS_URL), false);

		start().close();

		assertThat(warningLines(output)).as("the warnings after the start with ldaps server URLs").hasSize(1);
	}

	private ConfigurableApplicationContext start() {
		return CoreStartup.run(Map.of("OC_MASTER_KEY", MASTER_KEY), dataDir,
				CoreStartup.mongoUri(LocalMongo.uri(DATABASE)));
	}

	/**
	 * Stores 1 LDAP configuration in the settings document, as a save keeps it, with a secret reference as the bind
	 * password. A start reads no plaintext of the bind password.
	 */
	private static void storeTheLdapConfiguration(List<String> serverUrls, boolean plainLdap) {
		Document directory = new Document("id", "corp").append("server-urls", serverUrls)
			.append("bind-dn", "cn=reader,dc=example,dc=com")
			.append("bind-password", new Document("owner", "system").append("id", UUID.randomUUID().toString()))
			.append("user-search-base", "ou=people,dc=example,dc=com")
			.append("user-search-filter", "(uid={0})")
			.append("username-attribute", "uid")
			.append("email-attribute", "mail")
			.append("plain-ldap", plainLdap);
		settings().replaceOne(new Document("_id", "installation"),
				new Document("_id", "installation").append("ldap", new Document("directories", List.of(directory))),
				new ReplaceOptions().upsert(true));
	}

	private static MongoCollection<Document> settings() {
		return client.getDatabase(DATABASE).getCollection("settings");
	}

	/** The lines of the output that hold the warning of a server URL with {@code ldap}. */
	private static List<String> warningLines(CapturedOutput output) {
		return output.getAll().lines().filter(line -> line.contains(LdapDirectories.PLAIN_LDAP_WARNING)).toList();
	}

	private static String randomKey() {
		byte[] key = new byte[32];
		new SecureRandom().nextBytes(key);
		return Base64.getEncoder().encodeToString(key);
	}

}
