package io.opencelium.core.config.mongo;

import java.util.ArrayList;
import java.util.List;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.mongodb.ConnectionString;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import io.opencelium.core.testsupport.fake.FailingDnsClientProvider;

import static org.assertj.core.api.Assertions.assertThat;

class MongoConnectionTest {

	@Test
	void redactedHidesThePassword() {
		var connection = connection("mongodb://oc:s3cret@db.example:27017/opencelium?authSource=admin");

		assertThat(connection.redacted()).isEqualTo("mongodb://oc:****@db.example:27017/opencelium?authSource=admin");
	}

	@Test
	void redactedMasksSecretOptionValues() {
		var connection = connection("mongodb://db.example/x?authMechanism=MONGODB-AWS"
				+ "&authMechanismProperties=AWS_SESSION_TOKEN:tok123&proxyHost=p&proxyUsername=u&proxyPassword=pp456&appName=a");

		assertThat(connection.redacted()).isEqualTo("mongodb://db.example/x?authMechanism=MONGODB-AWS"
				+ "&authMechanismProperties=****&proxyHost=p&proxyUsername=u&proxyPassword=****&appName=a");
	}

	@Test
	void redactedMasksAPasswordTheDriverMisreadAsHostAndPort() {
		// Unencoded '/': the driver reads host "oc", port 1234, database "abc@db" and no credentials.
		var misread = new MongoConnection(new ConnectionString("mongodb://oc:1234/abc@db.example/x"), "x");

		assertThat(misread.redacted()).doesNotContain("1234").doesNotContain("abc");
	}

	@Test
	void redactShowsNoPartOfAPasswordThatIsNotUrlEncoded() {
		for (String uri : UnencodedPasswords.uris("mongodb")) {
			assertThat(MongoConnection.redact(uri)).as(uri).doesNotContain(UnencodedPasswords.PARTS);
		}
		for (String uri : UnencodedPasswords.uris("mongodb+srv")) {
			assertThat(MongoConnection.redact(uri)).as(uri).doesNotContain(UnencodedPasswords.PARTS);
		}
	}

	@Test
	void redactPutsNoPartOfAPasswordThatIsNotUrlEncodedIntoTheLogOfTheDriver() {
		// The driver logs the name of an option that it does not know, and a value that is no boolean, in lower case.
		List<String> uris = new ArrayList<>(UnencodedPasswords.uris("mongodb"));
		uris.add("mongodb://oc:1234@Qv7?Wj3=x@db.example");
		var logger = (Logger) LoggerFactory.getLogger("org.mongodb.driver.uri");
		Level previousLevel = logger.getLevel();
		var appender = new ListAppender<ILoggingEvent>();
		appender.start();
		logger.setLevel(Level.WARN);
		logger.addAppender(appender);
		try {
			uris.forEach(MongoConnection::redact);
		}
		finally {
			logger.detachAppender(appender);
			logger.setLevel(previousLevel);
		}

		assertThat(appender.list).extracting(ILoggingEvent::getFormattedMessage).allSatisfy(
				line -> assertThat(line.toLowerCase()).doesNotContain("zk9", "1234", "qv7", "5678", "wj3"));
	}

	@Test
	void redactHidesALoginWhoseAtSignIsMissingOrEncoded() {
		for (String uri : LoginsWithoutAtSign.URIS) {
			assertThat(MongoConnection.redact(uri)).as(uri)
					.isEqualTo(uri.startsWith("mongodb+srv") ? "mongodb+srv://****" : "mongodb://****");
		}
	}

	@Test
	void redactShowsTheHostWhenOnlyTheSlashOfThePasswordIsNotEncoded() {
		assertThat(MongoConnection.redact("mongodb://oc:s3/cret@db.example/oc"))
				.isEqualTo("mongodb://****@db.example/oc");
	}

	@Test
	void redactShowsNothingOfATextThatIsNoAddressAndHasNoScheme() {
		for (String text : List.of("oc:s3cret%40db.example/oc", "mongodb:/oc:s3cret%40db.example/oc",
				"jdbc:mongodb://oc:s3cret%40db.example/oc", "oc:s3cret")) {
			assertThat(MongoConnection.redact(text)).as(text).isEqualTo("****");
		}
	}

	@Test
	void redactedShowsThePlainAtSignsOfTheApplicationName() {
		assertThat(connection("mongodb://acct:s3cret@db.example:10255/?ssl=true&appName=@acct@").redacted())
				.isEqualTo("mongodb://acct:****@db.example:10255/?ssl=true&appName=@acct@");
	}

	@Test
	void redactShowsTheHostOfAnSrvUriWithAPlainAtSignInTheApplicationName() {
		assertThat(MongoConnection.redact("mongodb+srv://oc:s3cret@db.example/oc?appName=@acct@&w=1"))
				.isEqualTo("mongodb+srv://****@db.example/oc?appName=****&w=1");
	}

	@Test
	void redactShowsAnAddressWithoutALogin() {
		for (String uri : List.of("mongodb://localhost", "mongodb://db.example:27017/oc?appName=me%40home",
				"mongodb://a.example:27017,b.example,c.example:65535/oc?replicaSet=rs0", "mongodb://[::1]:27017/oc",
				"mongodb://[fe80::1%25eth0],db_1.example/oc", "mongodb+srv://cluster.example/oc?w=1", "localhost:27017",
				"my database")) {
			assertThat(MongoConnection.redact(uri)).isEqualTo(uri);
		}
	}

	@Test
	void redactedShowsAControlCharacterAsAQuestionMark() {
		assertThat(connection("mongodb://db.example/oc%1B%5B2J?appName=\u001B[2J").redacted())
				.isEqualTo("mongodb://db.example/oc?[2J?appName=?[2J");
	}

	@Test
	void redactMasksAnSrvUriWithoutADnsLookup() {
		// The DNS of this host fails; a parse of the URI would throw.
		String uri = "mongodb+srv://oc:s3cret@" + FailingDnsClientProvider.FAILING_HOST + "/opencelium";

		assertThat(MongoConnection.redact(uri))
				.isEqualTo("mongodb+srv://****@" + FailingDnsClientProvider.FAILING_HOST + "/opencelium");
	}

	@Test
	void redactHidesThePasswordOfAUriWithoutAConnection() {
		assertThat(MongoConnection.redact("mongodb://oc:s3cret@db.example/opencelium"))
				.isEqualTo("mongodb://oc:****@db.example/opencelium");
	}

	@Test
	void toStringNeverShowsThePassword() {
		var connection = connection("mongodb://oc:s3cret@db.example:27017/opencelium");

		assertThat(connection.toString()).doesNotContain("s3cret").contains("oc:****@db.example")
				.contains("source=spring.mongodb.uri");
		assertThat(connection.clusterKey().toString()).doesNotContain("s3cret");
	}

	@Test
	void maskUnparsedHidesEverythingUpToTheLastAtSign() {
		assertThat(MongoConnection.maskUnparsed("mongodb://oc:p@ss@db.example/x")).isEqualTo("mongodb://****@db.example/x");
		assertThat(MongoConnection.maskUnparsed("mongodb+srv://oc:s3cret@cluster.example/opencelium"))
				.isEqualTo("mongodb+srv://****@cluster.example/opencelium");
		assertThat(MongoConnection.maskUnparsed("mongodb://:s3cret@db.example/x")).isEqualTo("mongodb://****@db.example/x");
	}

	@Test
	void maskUnparsedCopesWithBrokenPrefixes() {
		for (String input : new String[] { "oc:s3cret@db.example/x", " mongodb://oc:s3cret@db.example/x",
				"mongodb:/oc:s3cret@db.example/x", "mongodb-srv://oc:s3cret@db.example/x", "jdbc:mongodb://oc:s3cret@db/x" }) {
			assertThat(MongoConnection.maskUnparsed(input)).as(input).doesNotContain("s3cret");
		}
	}

	@Test
	void maskUnparsedHidesSecretOptionsEvenWithAnAtSignInTheValue() {
		// The option can also be a part of the password, so the text before it is hidden too.
		assertThat(MongoConnection.maskUnparsed("mongodb://db.example/x?proxyPassword=a@b&w=1"))
				.isEqualTo("mongodb://****@&w=1");
		assertThat(MongoConnection.maskUnparsed("mongodb://db.example/x?proxyPassword=a@b&w=%zz"))
				.isEqualTo("mongodb://****");
		assertThat(MongoConnection.maskUnparsed("mongodb://db.example/x?w=1&proxyPassword=ab"))
				.isEqualTo("mongodb://db.example/x?w=1&proxyPassword=****");
	}

	@Test
	void redactedLeavesAnEncodedAtSignInTheOptionsAlone() {
		assertThat(connection("mongodb://db.example:27017/x?appName=me%40home").redacted())
				.isEqualTo("mongodb://db.example:27017/x?appName=me%40home");
	}

	@Test
	void redactedMasksUpToAPlainAtSignInTheOptions() {
		// "db.example:27017?replicaSet=me" can be a login with a password that is not URL-encoded.
		assertThat(connection("mongodb://db.example:27017?replicaSet=me@home").redacted())
				.isEqualTo("mongodb://****@home");
	}

	@Test
	void redactedKeepsUrisWithoutPassword() {
		assertThat(connection("mongodb://localhost:27017/opencelium").redacted())
				.isEqualTo("mongodb://localhost:27017/opencelium");
	}

	@Test
	void databasesOnTheSameClusterShareTheClusterKey() {
		assertThat(connection("mongodb://oc:pw@db.example/a?authSource=admin").clusterKey())
				.isEqualTo(connection("mongodb://oc:pw@db.example/b?authSource=admin").clusterKey());
	}

	@Test
	void defaultPortAndOptionOrderDoNotChangeTheClusterKey() {
		assertThat(connection("mongodb://db.example/a").clusterKey())
				.isEqualTo(connection("mongodb://db.example:27017/a").clusterKey());
		assertThat(connection("mongodb://db.example/a?w=1&retryWrites=false").clusterKey())
				.isEqualTo(connection("mongodb://db.example/a?retryWrites=false&w=1").clusterKey());
	}

	@Test
	void differentHostsCredentialsOrAuthSourcesGiveDifferentClusterKeys() {
		var base = connection("mongodb://oc:pw@db.example/a?authSource=admin").clusterKey();

		assertThat(connection("mongodb://oc:pw@other.example/a?authSource=admin").clusterKey()).isNotEqualTo(base);
		assertThat(connection("mongodb://oc:other@db.example/a?authSource=admin").clusterKey()).isNotEqualTo(base);
		// Without authSource the database path is the credential source, so these are different logins.
		assertThat(connection("mongodb://oc:pw@db.example/a").clusterKey())
				.isNotEqualTo(connection("mongodb://oc:pw@db.example/b").clusterKey());
	}

	private static MongoConnection connection(String uri) {
		var connectionString = new ConnectionString(uri);
		return new MongoConnection(connectionString, "x");
	}

}
