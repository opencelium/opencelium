package io.opencelium.core.config.mongo;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.env.MockEnvironment;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.config.DeploymentMode;
import io.opencelium.core.config.OpenCeliumProperties;
import io.opencelium.core.testsupport.fake.FailingDnsClientProvider;
import io.opencelium.execution.host.BootstrapPropertyException;

import static io.opencelium.core.config.DeploymentMode.CLOUD;
import static io.opencelium.core.config.DeploymentMode.SELF_HOST;
import static io.opencelium.core.config.BootstrapProperties.MONGODB_AUTHENTICATION_DATABASE;
import static io.opencelium.core.config.BootstrapProperties.MONGODB_DATABASE;
import static io.opencelium.core.config.BootstrapProperties.MONGODB_HOST;
import static io.opencelium.core.config.BootstrapProperties.MONGODB_PASSWORD;
import static io.opencelium.core.config.BootstrapProperties.MONGODB_URI;
import static io.opencelium.core.config.BootstrapProperties.MONGODB_USERNAME;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

class StaticMongoConnectionResolverTest {

	private static final TenantId TENANT = TenantId.SELF_HOST;

	private final MockEnvironment environment = new MockEnvironment();

	@TempDir
	Path tmp;

	@Test
	void selfModeResolvesSelfAndSystemToTheConfiguredDatabase() {
		environment.setProperty(MONGODB_URI, "mongodb://db.example:27017/oc_prod");

		var resolver = resolver(SELF_HOST);

		assertThat(resolver.resolve(TENANT).redacted()).isEqualTo("mongodb://db.example:27017/oc_prod");
		assertThat(resolver.resolve(TENANT).databaseName()).isEqualTo("oc_prod");
		assertThat(resolver.resolve(TenantId.SYSTEM)).isEqualTo(resolver.resolve(TENANT));
	}

	@Test
	void databaseDefaultsToOpenceliumWhenTheUriHasNoPath() {
		environment.setProperty(MONGODB_URI, "mongodb://db.example:27017");

		assertThat(resolver(SELF_HOST).resolve(TENANT).databaseName()).isEqualTo("opencelium");
	}

	@Test
	void databasePropertyOverridesTheUriPath() {
		environment.setProperty(MONGODB_URI, "mongodb://db.example:27017/from_uri");
		environment.setProperty(MONGODB_DATABASE, "from_property");

		assertThat(resolver(SELF_HOST).resolve(TENANT).databaseName()).isEqualTo("from_property");
	}

	@Test
	void bootHostAndPortPropertiesAreSupported() {
		environment.setProperty(MONGODB_HOST, "db.example");
		environment.setProperty("spring.mongodb.port", "27018");

		MongoConnection connection = resolver(SELF_HOST).resolve(TENANT);

		assertThat(connection.connectionString().getHosts()).containsExactly("db.example:27018");
		assertThat(connection.databaseName()).isEqualTo("opencelium");
		assertThat(connection.connectionString().getDatabase()).isEqualTo("opencelium");
	}

	@Test
	void uriTogetherWithHostIsRejected() {
		environment.setProperty(MONGODB_URI, "mongodb://db.example:27017/opencelium");
		environment.setProperty(MONGODB_HOST, "other.example");

		assertThatExceptionOfType(BootstrapPropertyException.class).isThrownBy(() -> resolver(SELF_HOST))
				.withMessageContaining("not both")
				.satisfies(failure -> assertThat(failure.propertyName()).isEqualTo("spring.mongodb.host"));
	}

	@Test
	void uriTogetherWithCredentialPropertiesIsRejectedBecauseBootWouldIgnoreThem() {
		environment.setProperty(MONGODB_URI, "mongodb://db.example:27017/opencelium");
		environment.setProperty(MONGODB_USERNAME, "oc");
		environment.setProperty(MONGODB_PASSWORD, "s3cret");

		assertThatExceptionOfType(BootstrapPropertyException.class).isThrownBy(() -> resolver(SELF_HOST))
				.withMessageContaining("spring.mongodb.username, spring.mongodb.password, not both")
				.withMessageContaining("Boot ignores them")
				.withMessageNotContaining("s3cret")
				.satisfies(failure -> assertThat(failure.propertyName()).isEqualTo("spring.mongodb.username"));
	}

	@Test
	void credentialsWithoutHostMeanLocalhostInSelfMode() {
		environment.setProperty(MONGODB_USERNAME, "oc");
		environment.setProperty(MONGODB_PASSWORD, "s3cret");
		environment.setProperty(MONGODB_AUTHENTICATION_DATABASE, "admin");

		MongoConnection connection = resolver(SELF_HOST).resolve(TENANT);

		// Boot writes the host without port; the driver then uses 27017.
		assertThat(connection.connectionString().getHosts()).containsExactly("localhost");
		assertThat(connection.connectionString().getCredential().getUserName()).isEqualTo("oc");
		assertThat(connection.connectionString().getCredential().getSource()).isEqualTo("admin");
		assertThat(connection.databaseName()).isEqualTo("opencelium");
	}

	@Test
	void cloudModeNeedsAnExplicitServerEvenWithCredentials() {
		environment.setProperty(MONGODB_USERNAME, "oc");

		assertThatExceptionOfType(BootstrapPropertyException.class).isThrownBy(() -> resolver(CLOUD))
				.withMessageContaining("cloud mode requires the system database URI explicitly");
	}

	@Test
	void cloudModeWithoutUriStopsNamingTheProperty() {
		assertThatExceptionOfType(BootstrapPropertyException.class).isThrownBy(() -> resolver(CLOUD))
				.withMessageContaining("cloud mode requires the system database URI explicitly")
				.satisfies(failure -> assertThat(failure.propertyName()).isEqualTo("spring.mongodb.uri"));
	}

	@Test
	void cloudModeResolvesTheSystemDatabase() {
		environment.setProperty(MONGODB_URI, "mongodb://sys.example:27017/oc_system");

		assertThat(resolver(CLOUD).resolve(TenantId.SYSTEM).databaseName()).isEqualTo("oc_system");
	}

	@Test
	void invalidUriStopsWithoutShowingThePassword() {
		environment.setProperty(MONGODB_URI, "mongodb://oc:s3cret@db.example:notaport/opencelium");

		assertThatExceptionOfType(BootstrapPropertyException.class).isThrownBy(() -> resolver(SELF_HOST))
				.withMessageContaining("not a valid MongoDB connection string")
				.withMessageNotContaining("s3cret")
				.satisfies(failure -> assertThat(failure.propertyName()).isEqualTo("spring.mongodb.uri"));
	}

	@Test
	void invalidUriWithUnencodedAtSignNeverShowsThePassword() {
		environment.setProperty(MONGODB_URI, "mongodb://oc:p@ss@db.example/opencelium");

		assertThatExceptionOfType(BootstrapPropertyException.class).isThrownBy(() -> resolver(SELF_HOST))
				.withMessage("'mongodb://****@db.example/opencelium' has a special character that is not URL-encoded:"
						+ " check the format mongodb://user:password@host:port/database?options and URL-encode special"
						+ " characters (@ : / ? # [ ] % space) in the user name and password. Write an '@' in the"
						+ " database name or in an option as %40.")
				.withMessageNotContaining("p@ss").withMessageNotContaining("ss@")
				.satisfies(failure -> assertThat(failure).hasNoCause());
	}

	@Test
	void uriWithoutSchemeNeverShowsThePassword() {
		environment.setProperty(MONGODB_URI, "oc:s3cret@db.example:27017/opencelium");

		assertThatExceptionOfType(BootstrapPropertyException.class).isThrownBy(() -> resolver(SELF_HOST))
				.withMessageNotContaining("s3cret");
	}

	@Test
	void invalidUriWithoutSecretsShowsTheParserMessage() {
		environment.setProperty(MONGODB_URI, "localhost:27017");

		assertThatExceptionOfType(BootstrapPropertyException.class).isThrownBy(() -> resolver(SELF_HOST))
				.withMessageContaining("must start with");
	}

	@Test
	void passwordTheDriverWouldMisreadAsHostAndPortIsRejected() {
		environment.setProperty(MONGODB_URI, "mongodb://oc:1234/abc@db.example/opencelium");

		assertThatExceptionOfType(BootstrapPropertyException.class).isThrownBy(() -> resolver(SELF_HOST))
				.withMessageContaining("not URL-encoded")
				.withMessageNotContaining("1234").withMessageNotContaining("abc");
	}

	@Test
	void parseUriShowsNoPartOfAPasswordThatIsNotUrlEncoded() {
		for (String uri : UnencodedPasswords.uris("mongodb")) {
			String shown;
			try {
				shown = StaticMongoConnectionResolver.parseUri(uri).redacted();
			}
			catch (BootstrapPropertyException ex) {
				assertThat(ex).as(uri).hasNoCause();
				shown = ex.getMessage();
			}
			assertThat(shown).as(uri).doesNotContain(UnencodedPasswords.PARTS);
		}
	}

	@Test
	void parseUriShowsNoPartOfALoginWhoseAtSignIsMissingOrEncoded() {
		for (String uri : LoginsWithoutAtSign.URIS) {
			assertThatExceptionOfType(BootstrapPropertyException.class).as(uri)
					.isThrownBy(() -> StaticMongoConnectionResolver.parseUri(uri))
					.satisfies(failure -> assertThat(failure).hasNoCause())
					.satisfies(failure -> assertThat(failure.getMessage()).doesNotContain(LoginsWithoutAtSign.PARTS));
		}
	}

	@Test
	void parseUriNamesEachRuleOfAnAddressWhenTheAddressIsNotValid() {
		// A wrong port and a login without its "@" look the same, so the message cannot name only one of them.
		for (String uri : new String[] { "mongodb://db.example:2701x/oc", "mongodb://::1/oc",
				"mongodb://db.example/a/b", "mongodb://oc:s3cret/oc" }) {
			assertThatExceptionOfType(BootstrapPropertyException.class).as(uri)
					.isThrownBy(() -> StaticMongoConnectionResolver.parseUri(uri))
					.withMessage("'mongodb://****' is not a valid MongoDB connection string: a host, a port or the"
							+ " database name is wrong, or the login has no '@' before the host. The URI starts with"
							+ " mongodb:// or mongodb+srv://. A port has 1 to 5 digits, mongodb+srv takes 1 host and no"
							+ " port, an IPv6 address needs square brackets, and a database name has no '/'. For a"
							+ " login, check the format"
							+ " mongodb://user:password@host:port/database?options and URL-encode special characters"
							+ " (@ : / ? # [ ] % space) in the user name and password. Only the '@' before the host"
							+ " stays as it is.");
		}
	}

	@Test
	void parseUriRefusesAPortOfAnSrvHostWithoutADnsLookup() {
		assertThatExceptionOfType(BootstrapPropertyException.class)
				.isThrownBy(() -> StaticMongoConnectionResolver
						.parseUri("mongodb+srv://" + FailingDnsClientProvider.FAILING_HOST + ":27017/oc"))
				.withMessageContaining("mongodb+srv takes 1 host and no port");
	}

	@Test
	void parseUriTakesASocketAndHostsWithAndWithoutAPort() {
		assertThat(StaticMongoConnectionResolver.parseUri("mongodb://%2Ftmp%2Fmongodb-27017.sock/oc").databaseName())
				.isEqualTo("oc");
		assertThat(StaticMongoConnectionResolver.parseUri("mongodb://oc:pw@a.example,[::1]:27018,10.0.0.1/oc")
				.connectionString().getHosts()).containsExactlyInAnyOrder("a.example", "[::1]:27018", "10.0.0.1");
	}

	@Test
	void parseUriRefusesAPasswordThatTheDriverWouldSplitWithoutADnsLookup() {
		// The driver would look up the DNS of "dns-fails.opencelium.invalid", which is a part of the password here.
		String uri = "mongodb+srv://oc:pa@" + FailingDnsClientProvider.FAILING_HOST + "/word@db.example/oc";

		assertThatExceptionOfType(BootstrapPropertyException.class)
				.isThrownBy(() -> StaticMongoConnectionResolver.parseUri(uri))
				.withMessageStartingWith("'mongodb+srv://****@db.example/oc' has a special character")
				.withMessageNotContaining(FailingDnsClientProvider.FAILING_HOST);
	}

	@Test
	void parseUriTakesAnEncodedAtSignInTheDatabaseAndTheOptions() {
		MongoConnection connection = StaticMongoConnectionResolver
				.parseUri("mongodb://oc:p%40ss%2Fw@db.example/my%40db?appName=me%40home");

		assertThat(connection.databaseName()).isEqualTo("my@db");
		assertThat(connection.connectionString().getApplicationName()).isEqualTo("me@home");
		assertThat(connection.connectionString().getPassword()).isEqualTo("p@ss/w".toCharArray());
	}

	@Test
	void parseUriTakesTheConnectionStringOfAzureCosmosDb() {
		// The service gives its users this form, with a plain "@" on each side of the application name.
		MongoConnection connection = StaticMongoConnectionResolver.parseUri("mongodb://acct:s3cret==@acct.example:10255/"
				+ "?ssl=true&replicaSet=globaldb&retrywrites=false&maxIdleTimeMS=120000&appName=@acct@");

		assertThat(connection.connectionString().getHosts()).containsExactly("acct.example:10255");
		assertThat(connection.connectionString().getPassword()).isEqualTo("s3cret==".toCharArray());
		assertThat(connection.connectionString().getApplicationName()).isEqualTo("@acct@");
		assertThat(connection.redacted()).contains("acct:****@acct.example:10255").doesNotContain("s3cret");
	}

	@Test
	void fromNamesTheVariableOfThePasswordInTheConnectionStringOfAzureCosmosDb() {
		environment.setProperty(MONGODB_URI, "mongodb://acct:${COSMOS_KEY}@acct.example:10255/?ssl=true&appName=@acct@");

		assertThatExceptionOfType(BootstrapPropertyException.class).isThrownBy(() -> resolver(SELF_HOST))
				.withMessageStartingWith("spring.mongodb.uri refers to COSMOS_KEY, which has no value");
	}

	@Test
	void parseUriRefusesAPlainAtSignInAnotherOption() {
		for (String options : new String[] { "replicaSet=rs@0", "appName=@acct@&replicaSet=rs@0",
				"xappName=me@home" }) {
			assertThatExceptionOfType(BootstrapPropertyException.class).as(options)
					.isThrownBy(() -> StaticMongoConnectionResolver.parseUri("mongodb://db.example/oc?" + options))
					.withMessageContaining("%40");
		}
	}

	@Test
	void placeholderBeforeAWrongAddressIsNotNamed() {
		// "${Zk9}@q7" can be the password when the "@" before the host is encoded.
		environment.setProperty(MONGODB_URI, "mongodb://oc:${Zk9}@q7%40db.example/opencelium");

		assertThatExceptionOfType(BootstrapPropertyException.class).isThrownBy(() -> resolver(SELF_HOST))
				.withMessageStartingWith("'mongodb://****' holds a ${...} placeholder")
				.satisfies(failure -> assertThat(failure.action()).hasValueSatisfying(
						action -> assertThat(action).doesNotContain("Zk9")));
	}

	@Test
	void hostPropertyWithALoginIsRejectedWithoutShowingIt() {
		environment.setProperty("spring.mongodb.port", "27017");
		for (String host : new String[] { "oc:pa@ss/word@db.example", "oc:s3cret%40db.example", "oc:s3cret" }) {
			environment.setProperty(MONGODB_HOST, host);

			assertThatExceptionOfType(BootstrapPropertyException.class).as(host).isThrownBy(() -> resolver(SELF_HOST))
					.withMessage("spring.mongodb.host is not the address of a server. Use a host name, an IPv4"
							+ " address or an IPv6 address in square brackets, with an optional port of 1 to 5 digits."
							+ " Set the login with spring.mongodb.username and spring.mongodb.password.")
					.satisfies(failure -> assertThat(failure.propertyName()).isEqualTo("spring.mongodb.host"))
					.satisfies(failure -> assertThat(failure).hasNoCause());
		}
	}

	@Test
	void additionalHostWithALoginIsRejectedWithoutShowingIt() {
		environment.setProperty(MONGODB_HOST, "db.example");
		for (String host : new String[] { "oc:s3cret@db3.example", "oc:s3cret%40db3.example:27017" }) {
			environment.setProperty("spring.mongodb.additional-hosts", "db2.example," + host);

			assertThatExceptionOfType(BootstrapPropertyException.class).as(host).isThrownBy(() -> resolver(SELF_HOST))
					.withMessageStartingWith("spring.mongodb.additional-hosts is not the address of a server")
					.withMessageNotContaining("s3cret").satisfies(failure -> assertThat(failure.propertyName())
							.isEqualTo("spring.mongodb.additional-hosts"));
		}
	}

	@Test
	void portThatIsNoPortNumberIsRejectedWithoutShowingTheValue() {
		environment.setProperty(MONGODB_HOST, "db.example");
		// The last one is a whole URI in the wrong property.
		for (String port : new String[] { "2701x", "27017.5", "0", "-1", "65536", "99999999999",
				"mongodb://oc:s3cret@db.example/oc" }) {
			environment.setProperty("spring.mongodb.port", port);

			assertThatExceptionOfType(BootstrapPropertyException.class).as(port).isThrownBy(() -> resolver(SELF_HOST))
					.withMessage("spring.mongodb.port is not a number from 1 to 65535.")
					// With a URI the port must go, so the default advice to set the property would be wrong.
					.satisfies(failure -> assertThat(failure.action())
							.hasValue("Correct the value of spring.mongodb.port, or remove it."))
					.satisfies(failure -> assertThat(failure.propertyName()).isEqualTo("spring.mongodb.port"))
					// The exception of the binder quotes the value.
					.satisfies(failure -> assertThat(failure).hasNoCause());
		}
	}

	@Test
	void valueOfAWrongTypeIsRejectedWithoutShowingTheValue() {
		for (String property : new String[] { "spring.mongodb.ssl.enabled", "spring.mongodb.representation.uuid" }) {
			var wrongType = new MockEnvironment().withProperty(property, "s3cret");

			assertThatExceptionOfType(BootstrapPropertyException.class).as(property)
					.isThrownBy(() -> StaticMongoConnectionResolver.from(SELF_HOST, wrongType))
					.withMessage(property + " does not have a valid value.")
					.satisfies(failure -> assertThat(failure.propertyName()).isEqualTo(property))
					.satisfies(failure -> assertThat(failure).hasNoCause());
		}
	}

	@Test
	void hostPropertiesTakeHostsWithAndWithoutAPort() {
		environment.setProperty(MONGODB_HOST, "[::1]:27018");
		environment.setProperty("spring.mongodb.additional-hosts", "db_2.example:27019,10.0.0.1");

		assertThat(resolver(SELF_HOST).resolve(TENANT).connectionString().getHosts())
				.containsExactlyInAnyOrder("[::1]:27018", "db_2.example:27019", "10.0.0.1");
	}

	@Test
	void controlCharacterInTheDriverMessageShowsAsAQuestionMark() {
		// From a DNS server, and from an option that the driver quotes.
		for (String uri : new String[] { "mongodb+srv://" + FailingDnsClientProvider.HOSTILE_HOST + "/oc",
				"mongodb://db.example/oc?\u001B[2J" }) {
			environment.setProperty(MONGODB_URI, uri);

			assertThatExceptionOfType(BootstrapPropertyException.class).isThrownBy(() -> resolver(SELF_HOST))
					.withMessageContaining("?[2").withMessageNotContaining("\u001B");
		}
	}

	@Test
	void controlCharacterInTheDriverMessageOfHostPropertiesShowsAsAQuestionMark() {
		environment.setProperty(MONGODB_HOST, FailingDnsClientProvider.HOSTILE_HOST);
		environment.setProperty("spring.mongodb.protocol", "mongodb+srv");

		assertThatExceptionOfType(BootstrapPropertyException.class).isThrownBy(() -> resolver(SELF_HOST))
				.withMessageContaining("?[2").withMessageNotContaining("\u001B");

		environment.setProperty(MONGODB_HOST, "db.example");
		environment.setProperty("spring.mongodb.protocol", "mongodb");
		environment.setProperty("spring.mongodb.replica-set-name", "rs0&\u001B[2J");

		assertThatExceptionOfType(BootstrapPropertyException.class).isThrownBy(() -> resolver(SELF_HOST))
				.withMessageContaining("?[2").withMessageNotContaining("\u001B");
	}

	@Test
	void fromNamesTheEnvFileWhenThePasswordHasNoValue() throws IOException {
		// What the binder leaves when the yml file refers to a variable that neither the process nor the file has.
		Path config = configurationDirectory();
		Path envFile = Files.writeString(config.resolve("opencelium.env"), "OC_OTHER=x\n");
		environment.setProperty(MONGODB_URI, "mongodb://oc:${OC_MONGO_PASSWORD}@db.example/opencelium");

		assertThatExceptionOfType(BootstrapPropertyException.class).isThrownBy(() -> resolver(SELF_HOST))
				.withMessageContaining("OC_MONGO_PASSWORD").withMessageContaining(envFile.toString())
				.withMessageNotContaining("no env file")
				.satisfies(failure -> assertThat(failure.propertyName()).isEqualTo("spring.mongodb.uri"))
				.satisfies(failure -> assertThat(failure.action()).hasValueSatisfying(action -> assertThat(action)
						.contains("OC_MONGO_PASSWORD=").contains(envFile.toString()).doesNotContain("set -a")));
	}

	@Test
	void fromNamesTheVariableWhenTheWholeUriPlaceholderHasNoValue() throws IOException {
		// What the binder leaves when the yml file holds only the placeholder of the whole URI.
		Path config = configurationDirectory();
		Path envFile = Files.writeString(config.resolve("opencelium.env"), "OC_OTHER=x\n");
		environment.setProperty(MONGODB_URI, "${OC_MONGO_URI}");

		assertThatExceptionOfType(BootstrapPropertyException.class).isThrownBy(() -> resolver(SELF_HOST))
				.withMessage("spring.mongodb.uri refers to OC_MONGO_URI, which has no value in the environment of this"
						+ " process or in the env file " + envFile + ".")
				.satisfies(failure -> assertThat(failure.action()).hasValue("Add the line OC_MONGO_URI=<value> to "
						+ envFile + ", or set OC_MONGO_URI in the environment of the process."));
	}

	@Test
	void fromSaysNoEnvFileExistsWhenThereIsNone() throws IOException {
		Path envFile = configurationDirectory().resolve("opencelium.env");
		environment.setProperty(MONGODB_URI, "mongodb://oc:${OC_MONGO_PASSWORD}@db.example/opencelium");

		assertThatExceptionOfType(BootstrapPropertyException.class).isThrownBy(() -> resolver(SELF_HOST))
				.withMessageContaining("OC_MONGO_PASSWORD").withMessageContaining("no env file")
				.withMessageContaining(envFile.toString());
	}

	@Test
	void placeholderInsideThePasswordNeverShowsThePassword() {
		for (String uri : new String[] {"mongodb://oc:Ab${9xq@db.example:27017/opencelium",
				"mongodb://oc:q7${Zk9}w2@db.example/opencelium",
				"mongodb://oc:${Zk9}@q7/w2@db.example/opencelium"}) {
			environment.setProperty(MONGODB_URI, uri);

			assertThatExceptionOfType(BootstrapPropertyException.class).isThrownBy(() -> resolver(SELF_HOST))
					.withMessageContaining("placeholder").withMessageContaining("db.example")
					.withMessageNotContaining("9xq").withMessageNotContaining("Zk9").withMessageNotContaining("q7")
					.withMessageNotContaining("w2")
					.satisfies(failure -> assertThat(failure.action()).hasValueSatisfying(action -> assertThat(action)
							.doesNotContain("9xq").doesNotContain("Zk9")));
		}
	}

	@Test
	void srvAddressWhoseDnsLookupFailsStopsNamingTheHostWithoutThePassword() {
		environment.setProperty(MONGODB_URI,
				"mongodb+srv://oc:s3cret@" + FailingDnsClientProvider.FAILING_HOST + "/opencelium");

		assertThatExceptionOfType(BootstrapPropertyException.class).isThrownBy(() -> resolver(SELF_HOST))
				.withMessageContaining(FailingDnsClientProvider.FAILING_HOST).withMessageNotContaining("s3cret")
				.satisfies(failure -> assertThat(failure.propertyName()).isEqualTo("spring.mongodb.uri"));
	}

	@Test
	void hostStyleSrvAddressWhoseDnsLookupFailsStopsNamingThePropertiesWithoutThePassword() {
		environment.setProperty(MONGODB_HOST, FailingDnsClientProvider.FAILING_HOST);
		environment.setProperty("spring.mongodb.protocol", "mongodb+srv");
		environment.setProperty(MONGODB_USERNAME, "oc");
		environment.setProperty(MONGODB_PASSWORD, "s3cret");

		assertThatExceptionOfType(BootstrapPropertyException.class).isThrownBy(() -> resolver(SELF_HOST))
				.withMessageContaining("spring.mongodb.host").withMessageContaining("spring.mongodb.protocol")
				.withMessageContaining(FailingDnsClientProvider.FAILING_HOST).withMessageNotContaining("s3cret")
				.satisfies(failure -> assertThat(failure.propertyName()).isEqualTo("spring.mongodb.host"));
	}

	@Test
	void parseUriAppliesTheRulesOfTheStartWithoutAnEnvironment() {
		assertThat(StaticMongoConnectionResolver.parseUri("mongodb://db.example:27017/oc_prod").databaseName())
				.isEqualTo("oc_prod");
		assertThat(StaticMongoConnectionResolver.parseUri("mongodb://db.example:27017").databaseName())
				.isEqualTo("opencelium");
		assertThatExceptionOfType(BootstrapPropertyException.class)
				.isThrownBy(() -> StaticMongoConnectionResolver.parseUri("mongodb://oc:p@ss@db.example/opencelium"))
				.withMessageContaining("URL-encode").withMessageNotContaining("p@ss");
	}

	@Test
	void proxyPasswordIsRejectedBecauseTheDriverLogsIt() {
		environment.setProperty(MONGODB_URI,
				"mongodb://db.example/opencelium?proxyHost=proxy.example&proxyUsername=u&proxyPassword=pp456");

		assertThatExceptionOfType(BootstrapPropertyException.class).isThrownBy(() -> resolver(SELF_HOST))
				.withMessageContaining("proxyPassword").withMessageNotContaining("pp456")
				.satisfies(failure -> assertThat(failure.propertyName()).isEqualTo("spring.mongodb.uri"));
	}

	@Test
	void conflictTellsTheOperatorWhatToRemove() {
		environment.setProperty(MONGODB_URI, "mongodb://db.example:27017/opencelium");
		environment.setProperty(MONGODB_HOST, "other.example");

		assertThatExceptionOfType(BootstrapPropertyException.class).isThrownBy(() -> resolver(SELF_HOST))
				.satisfies(failure -> assertThat(failure.action()).hasValueSatisfying(action -> assertThat(action)
						.startsWith("Remove spring.mongodb.host, or remove spring.mongodb.uri")));
	}

	@Test
	void sourceNamesTheStyleOfConfiguration() {
		environment.setProperty(MONGODB_HOST, "db.example");
		assertThat(resolver(SELF_HOST).resolve(TENANT).source()).isEqualTo("spring.mongodb.host");

		var uriEnvironment = new MockEnvironment().withProperty(MONGODB_URI, "mongodb://db.example/x");
		var properties = new OpenCeliumProperties(SELF_HOST, Path.of("/unused"), Optional.empty());
		assertThat(StaticMongoConnectionResolver.from(properties, uriEnvironment).resolve(TENANT).source())
				.isEqualTo("spring.mongodb.uri");
	}

	@Test
	void emptyDatabasePropertyStopsNamingIt() {
		environment.setProperty(MONGODB_URI, "mongodb://db.example:27017/opencelium");
		environment.setProperty(MONGODB_DATABASE, "");

		assertThatExceptionOfType(BootstrapPropertyException.class).isThrownBy(() -> resolver(SELF_HOST))
				.withMessageStartingWith("'' is not a valid MongoDB database name")
				.satisfies(failure -> assertThat(failure.propertyName()).isEqualTo("spring.mongodb.database"));
	}

	@Test
	void invalidDatabaseNameInHostModeStopsNamingIt() {
		environment.setProperty(MONGODB_HOST, "db.example");
		environment.setProperty(MONGODB_DATABASE, "bad.name");

		assertThatExceptionOfType(BootstrapPropertyException.class).isThrownBy(() -> resolver(SELF_HOST))
				.satisfies(failure -> assertThat(failure.propertyName()).isEqualTo("spring.mongodb.database"));
	}

	@Test
	void databasePropertyWithAWholeUriIsRejectedWithoutShowingThePassword() {
		for (String uri : new String[] { "mongodb://oc:s3cret@db.example/oc",
				"mongodb+srv://oc:s3cret%40db.example/oc" }) {
			environment.setProperty(MONGODB_HOST, "db.example");
			environment.setProperty(MONGODB_DATABASE, uri);

			assertThatExceptionOfType(BootstrapPropertyException.class).as(uri).isThrownBy(() -> resolver(SELF_HOST))
					.withMessageContaining("is not a valid MongoDB database name").withMessageNotContaining("s3cret")
					.satisfies(failure -> assertThat(failure.propertyName()).isEqualTo("spring.mongodb.database"));
		}
	}

	@Test
	void controlCharacterInTheDatabaseNameShowsAsAQuestionMark() {
		environment.setProperty(MONGODB_HOST, "db.example");
		environment.setProperty(MONGODB_DATABASE, "bad name\u001Bc");

		assertThatExceptionOfType(BootstrapPropertyException.class).isThrownBy(() -> resolver(SELF_HOST))
				.withMessageContaining("'bad name?c'").withMessageNotContaining("\u001B");
	}

	@Test
	void passwordWithoutUsernameIsRejectedBecauseBootWouldIgnoreIt() {
		environment.setProperty(MONGODB_HOST, "db.example");
		environment.setProperty(MONGODB_PASSWORD, "s3cret");

		assertThatExceptionOfType(BootstrapPropertyException.class).isThrownBy(() -> resolver(SELF_HOST))
				.withMessageContaining("spring.mongodb.password is set but spring.mongodb.username is not")
				.withMessageNotContaining("s3cret")
				.satisfies(failure -> assertThat(failure.propertyName()).isEqualTo("spring.mongodb.username"));
	}

	@Test
	void authenticationDatabaseWithoutUsernameIsRejected() {
		environment.setProperty(MONGODB_HOST, "db.example");
		environment.setProperty(MONGODB_AUTHENTICATION_DATABASE, "admin");

		assertThatExceptionOfType(BootstrapPropertyException.class).isThrownBy(() -> resolver(SELF_HOST))
				.satisfies(failure -> assertThat(failure.propertyName()).isEqualTo("spring.mongodb.username"));
	}

	@Test
	void spaceInHostStylePasswordIsRejectedBecauseBootWouldCorruptIt() {
		environment.setProperty(MONGODB_HOST, "db.example");
		environment.setProperty(MONGODB_USERNAME, "oc");
		environment.setProperty(MONGODB_PASSWORD, "pa ss");

		assertThatExceptionOfType(BootstrapPropertyException.class).isThrownBy(() -> resolver(SELF_HOST))
				.withMessageContaining("contains a space").withMessageNotContaining("pa ss")
				.satisfies(failure -> assertThat(failure.propertyName()).isEqualTo("spring.mongodb.password"));
	}

	@Test
	void sslAndUuidPropertiesAreRejectedInsteadOfIgnored() {
		assertRejected("spring.mongodb.ssl.enabled", "true", "tls=true");
		assertRejected("spring.mongodb.ssl.bundle", "corporate", "tls=true");
		assertRejected("spring.mongodb.representation.uuid", "java-legacy", "uuidRepresentation=");
	}

	private void assertRejected(String property, String value, String uriOption) {
		var env = new MockEnvironment().withProperty(MONGODB_URI, "mongodb://db.example/x")
				.withProperty(property, value);
		var properties = new OpenCeliumProperties(SELF_HOST, Path.of("/unused"), Optional.empty());

		assertThatExceptionOfType(BootstrapPropertyException.class)
				.isThrownBy(() -> StaticMongoConnectionResolver.from(properties, env)).as(property)
				.satisfies(failure -> assertThat(failure.propertyName()).isEqualTo(property))
				.satisfies(failure -> assertThat(failure.action()).hasValueSatisfying(
						action -> assertThat(action).contains(uriOption)));
	}

	@Test
	void otherTenantsAreNotRoutedYet() {
		environment.setProperty(MONGODB_URI, "mongodb://sys.example:27017/oc_system");

		assertThatExceptionOfType(UnsupportedOperationException.class)
				.isThrownBy(() -> resolver(CLOUD).resolve(TenantId.of("acme")))
				.withMessageContaining("acme");
	}

	/** A configuration directory that Boot reads as an additional location, with an empty application.yml. */
	private Path configurationDirectory() throws IOException {
		Path config = Files.createDirectories(tmp.resolve("config"));
		Files.writeString(config.resolve("application.yml"), "");
		environment.setProperty("spring.config.additional-location", "optional:file:" + config + "/");
		return config;
	}

	private StaticMongoConnectionResolver resolver(DeploymentMode mode) {
		var properties = new OpenCeliumProperties(mode, Path.of("/unused"), Optional.empty());
		return StaticMongoConnectionResolver.from(properties, environment);
	}

}
