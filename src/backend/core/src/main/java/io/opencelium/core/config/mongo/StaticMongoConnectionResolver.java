package io.opencelium.core.config.mongo;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.mongodb.ConnectionString;
import com.mongodb.MongoConfigurationException;
import com.mongodb.MongoNamespace;
import org.bson.UuidRepresentation;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.mongodb.autoconfigure.MongoProperties;
import org.springframework.boot.mongodb.autoconfigure.PropertiesMongoConnectionDetails;
import org.springframework.core.env.Environment;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.config.BootstrapProperties;
import io.opencelium.core.config.DeploymentMode;
import io.opencelium.core.config.OpenCeliumProperties;
import io.opencelium.core.config.TerminalText;
import io.opencelium.execution.host.BootstrapPropertyException;
import io.opencelium.execution.host.EnvFileEnvironmentPostProcessor;

import static io.opencelium.core.config.BootstrapProperties.MONGODB_ADDITIONAL_HOSTS;
import static io.opencelium.core.config.BootstrapProperties.MONGODB_AUTHENTICATION_DATABASE;
import static io.opencelium.core.config.BootstrapProperties.MONGODB_DATABASE;
import static io.opencelium.core.config.BootstrapProperties.MONGODB_HOST;
import static io.opencelium.core.config.BootstrapProperties.MONGODB_PASSWORD;
import static io.opencelium.core.config.BootstrapProperties.MONGODB_URI;
import static io.opencelium.core.config.BootstrapProperties.MONGODB_USERNAME;
import static io.opencelium.core.config.BootstrapProperties.mongoAddressPropertiesSet;

public final class StaticMongoConnectionResolver implements MongoConnectionResolver {

	public static final String DEFAULT_DATABASE = "opencelium";

	/** Spring resolves each placeholder that it can, so one that is left has no value. */
	private static final String PLACEHOLDER_START = "${";

	private static final Pattern URI_PLACEHOLDER = Pattern.compile("^\\$\\{([A-Za-z_][A-Za-z0-9_]*)}$");

	/**
	 * The name of a placeholder is safe to show only when it stands for the whole URI or, as here, for the whole
	 * password: each other placeholder can be a part of a password.
	 */
	private static final Pattern PASSWORD_PLACEHOLDER = Pattern.compile(
			"^mongodb(?:\\+srv)?://[^:/?@]+:\\$\\{([A-Za-z_][A-Za-z0-9_]*)}@[^/?@]*(?:[/?][^@]*)?$");

	private static final String ENCODING_HINT = "check the format mongodb://user:password@host:port/database?options"
			+ " and URL-encode special characters (@ : / ? # [ ] % space) in the user name and password";

	private final DeploymentMode mode;

	private final MongoConnection connection;

	private StaticMongoConnectionResolver(DeploymentMode mode, MongoConnection connection) {
		this.mode = mode;
		this.connection = connection;
	}

	public static StaticMongoConnectionResolver from(OpenCeliumProperties properties, Environment environment) {
		return from(properties.deploymentMode(), environment);
	}

	public static StaticMongoConnectionResolver from(DeploymentMode mode, Environment environment) {
		MongoProperties mongo = bind(Binder.get(environment));
		rejectConnectionOptionProperties(mongo);
		List<String> addressProperties = mongoAddressPropertiesSet(mongo);
		if (mongo.getUri() != null) {
			if (!addressProperties.isEmpty()) {
				String names = String.join(", ", addressProperties);
				throw new BootstrapPropertyException(addressProperties.getFirst(),
						"Set either " + MONGODB_URI + " or " + names + ", not both: with a URI, Boot ignores "
								+ (addressProperties.size() == 1 ? "it" : "them") + ".",
						"Remove " + names + ", or remove " + MONGODB_URI
								+ " and describe the server with the spring.mongodb.host/port/username/... properties only.",
						null);
			}
			if (mongo.getUri().contains(PLACEHOLDER_START)) {
				throw unresolvedPlaceholder(mongo.getUri(), PlaceholderLookup.atStart(environment));
			}
			return new StaticMongoConnectionResolver(mode, fromUri(mongo));
		}
		if (mode.mongoUriHasDefault() ? addressProperties.isEmpty() : mongo.getHost() == null) {
			throw new BootstrapPropertyException(MONGODB_URI, mode.mongoUriHasDefault()
					? MONGODB_URI + " is not set and no default was applied."
					: mode.propertyValue() + " mode requires the system database URI explicitly;"
							+ " no default is applied in " + mode.propertyValue() + " mode.");
		}
		return new StaticMongoConnectionResolver(mode, fromHostProperties(mongo, addressProperties));
	}

	public static MongoConnection parseUri(String uri) {
		return fromUri(uri, null);
	}

	private static MongoProperties bind(Binder binder) {
		var mongo = new MongoProperties();
		if (!binder.bind(MONGODB_URI, String.class).isBound()) {
			// Boot would put "test" into the URI, where the server also checks the login when no authentication
			// database is set. A configured database replaces this default.
			mongo.setDatabase(DEFAULT_DATABASE);
		}
		return BootstrapProperties.bindMongo(binder, mongo);
	}

	/**
	 * Boot applies these properties in its client customizer, which core excludes: without an error, they would have no
	 * effect.
	 */
	private static void rejectConnectionOptionProperties(MongoProperties mongo) {
		if (mongo.getSsl().getBundle() != null) {
			throw unsupported("spring.mongodb.ssl.bundle", "tls=true (the JVM trust store is used)");
		}
		if (mongo.getSsl().isEnabled()) {
			throw unsupported("spring.mongodb.ssl.enabled", "tls=true");
		}
		if (mongo.getRepresentation().getUuid() != UuidRepresentation.UNSPECIFIED) {
			throw unsupported("spring.mongodb.representation.uuid", "uuidRepresentation=standard (or javaLegacy, ...)");
		}
	}

	private static BootstrapPropertyException unsupported(String property, String uriOption) {
		return new BootstrapPropertyException(property,
				property + " is not supported: the MongoDB client is configured from the connection string only.",
				"Remove " + property + " and add " + uriOption + " to " + MONGODB_URI
						+ " (a host-style configuration has to move to " + MONGODB_URI + " for this).",
				null);
	}

	private static MongoConnection fromUri(MongoProperties mongo) {
		return fromUri(mongo.getUri(), mongo.getDatabase());
	}

	private static MongoConnection fromUri(String uri, String databaseProperty) {
		if (uri.contains(PLACEHOLDER_START)) {
			throw unresolvedPlaceholder(uri, PlaceholderLookup.PROCESS_ONLY);
		}
		// Before the parse: for mongodb+srv, the driver would look up a part of the password in the DNS.
		if (MongoConnection.hasMisplacedAtSign(uri)) {
			throw new BootstrapPropertyException(MONGODB_URI, "'" + MongoConnection.maskUnparsed(uri)
					+ "' has a special character that is not URL-encoded: " + ENCODING_HINT
					+ ". Write an '@' in the database name or in an option as %40.");
		}
		if (!MongoConnection.hasValidAddress(uri)) {
			throw new BootstrapPropertyException(MONGODB_URI, "'" + MongoConnection.maskUnparsed(uri)
					+ "' is not a valid MongoDB connection string: a host, a port or the database name is wrong, or the"
					+ " login has no '@' before the host. The URI starts with mongodb:// or mongodb+srv://. A port has"
					+ " 1 to 5 digits, mongodb+srv takes 1 host and no port, an IPv6 address needs square brackets, and"
					+ " a database name has no '/'. For a login, " + ENCODING_HINT
					+ ". Only the '@' before the host stays as it is.");
		}
		ConnectionString connectionString;
		try {
			connectionString = new ConnectionString(uri);
		}
		catch (IllegalArgumentException ex) {
			// The message of the driver can quote a part of the URI.
			boolean secret = MongoConnection.mayContainSecret(uri);
			throw new BootstrapPropertyException(MONGODB_URI, "'" + MongoConnection.maskUnparsed(uri)
					+ "' is not a valid MongoDB connection string: " + (secret ? ENCODING_HINT : printable(ex)) + ".",
					null, secret ? null : ex);
		}
		catch (MongoConfigurationException ex) {
			// From the DNS lookup of mongodb+srv: the message names the host and no secret.
			throw new BootstrapPropertyException(MONGODB_URI, "'" + MongoConnection.maskUnparsed(uri)
					+ "' cannot be used: " + printable(ex) + ".", ex);
		}
		if (connectionString.getProxyPassword() != null) {
			throw new BootstrapPropertyException(MONGODB_URI, "proxyPassword in " + MONGODB_URI + " is not supported:"
					+ " the MongoDB Java driver 5.8 logs the proxy password in plain text.");
		}
		boolean fromProperty = databaseProperty != null;
		String database = fromProperty ? databaseProperty
				: connectionString.getDatabase() != null ? connectionString.getDatabase() : DEFAULT_DATABASE;
		validateDatabaseName(database, fromProperty ? MONGODB_DATABASE : MONGODB_URI);
		return new MongoConnection(connectionString, database, MONGODB_URI);
	}

	private static BootstrapPropertyException unresolvedPlaceholder(String uri, PlaceholderLookup lookup) {
		Matcher named = URI_PLACEHOLDER.matcher(uri);
		if (!named.matches() && MongoConnection.hasValidAddress(uri)) {
			named = PASSWORD_PLACEHOLDER.matcher(MongoConnection.maskApplicationName(uri));
		}
		if (named.matches()) {
			String variable = named.group(1);
			return new BootstrapPropertyException(MONGODB_URI,
					MONGODB_URI + " refers to " + variable + ", which has no value in " + lookup.lookedIn() + ".",
					lookup.setIn().map(file -> "Add the line " + variable + "=<value> to " + file + ", or set "
							+ variable + " in the environment of the process.").orElse("Set " + variable + "."),
					null);
		}
		return new BootstrapPropertyException(MONGODB_URI, "'" + MongoConnection.maskUnparsed(uri)
				+ "' holds a ${...} placeholder that has no value in " + lookup.lookedIn() + ".",
				"Set the variable that the placeholder names" + lookup.setIn().map(file -> ", in " + file + " or in the"
						+ " environment of the process").orElse("") + ". In a password, URL-encode $ as %24 and { as %7B.",
				null);
	}

	private record PlaceholderLookup(String lookedIn, Optional<String> setIn) {

		static final PlaceholderLookup PROCESS_ONLY = new PlaceholderLookup("the environment of this process",
				Optional.empty());

		static PlaceholderLookup atStart(Environment environment) {
			Optional<Path> envFile = EnvFileEnvironmentPostProcessor.envFile(environment);
			if (envFile.isEmpty()) {
				return new PlaceholderLookup("the environment of this process, and there is no env file, because no"
						+ " configuration file was found", Optional.of(EnvFileEnvironmentPostProcessor.FILE_NAME
								+ " next to application.yml"));
			}
			String file = envFile.get().toString();
			if (Files.exists(envFile.get())) {
				return new PlaceholderLookup("the environment of this process or in the env file " + file,
						Optional.of(file));
			}
			return new PlaceholderLookup("the environment of this process, and there is no env file at " + file,
					Optional.of("a new env file " + file));
		}

	}

	private static MongoConnection fromHostProperties(MongoProperties mongo, List<String> addressProperties) {
		if (mongo.getUsername() == null) {
			if (mongo.getPassword() != null) {
				throw withoutUsername(MONGODB_PASSWORD);
			}
			if (mongo.getAuthenticationDatabase() != null) {
				throw withoutUsername(MONGODB_AUTHENTICATION_DATABASE);
			}
		}
		if (mongo.getUsername() != null && mongo.getUsername().contains(" ")) {
			throw spaceInCredential(MONGODB_USERNAME);
		}
		if (mongo.getPassword() != null && new String(mongo.getPassword()).contains(" ")) {
			throw spaceInCredential(MONGODB_PASSWORD);
		}
		rejectWrongHosts(mongo);
		validateDatabaseName(mongo.getDatabase(), MONGODB_DATABASE);
		try {
			// No SslBundles: the connection string does not use them.
			var connectionString = new PropertiesMongoConnectionDetails(mongo, null).getConnectionString();
			return new MongoConnection(connectionString, mongo.getDatabase(), MONGODB_HOST);
		}
		catch (IllegalArgumentException ex) {
			boolean secret = mongo.getUsername() != null || mongo.getPassword() != null;
			throw new BootstrapPropertyException(addressProperties.getFirst(),
					"The connection string built from " + String.join(", ", addressProperties) + " is not valid: "
							+ (secret ? ENCODING_HINT : printable(ex)) + ".",
					null, secret ? null : ex);
		}
		catch (MongoConfigurationException ex) {
			throw new BootstrapPropertyException(addressProperties.getFirst(),
					"The connection string built from " + String.join(", ", addressProperties) + " cannot be used: "
							+ printable(ex) + ".", ex);
		}
	}

	private static String printable(RuntimeException driverFailure) {
		return TerminalText.printable(String.valueOf(driverFailure.getMessage()));
	}

	/** Boot does not URL-encode a host, so the driver could read a login in it as a host and show it in an error. */
	private static void rejectWrongHosts(MongoProperties mongo) {
		if (mongo.getHost() != null && !MongoConnection.isHostList(mongo.getHost())) {
			throw wrongHost(MONGODB_HOST);
		}
		List<String> additionalHosts = mongo.getAdditionalHosts();
		if (additionalHosts != null && !additionalHosts.stream().allMatch(MongoConnection::isHostList)) {
			throw wrongHost(MONGODB_ADDITIONAL_HOSTS);
		}
	}

	private static BootstrapPropertyException wrongHost(String property) {
		return new BootstrapPropertyException(property, property + " is not the address of a server. Use a host name,"
				+ " an IPv4 address or an IPv6 address in square brackets, with an optional port of 1 to 5 digits. Set"
				+ " the login with " + MONGODB_USERNAME + " and " + MONGODB_PASSWORD + ".", "Correct " + property + ".",
				null);
	}

	private static BootstrapPropertyException withoutUsername(String property) {
		return new BootstrapPropertyException(MONGODB_USERNAME,
				property + " is set but " + MONGODB_USERNAME + " is not; Boot ignores it without a user name.",
				"Set " + MONGODB_USERNAME + ", or remove " + property + ".", null);
	}

	private static BootstrapPropertyException spaceInCredential(String property) {
		return new BootstrapPropertyException(property, property + " contains a space, which Spring Boot encodes"
				+ " as '+' when it builds the connection string, so the login would fail.",
				"Remove " + property + " and put the credentials into " + MONGODB_URI
						+ " instead, writing the space as %20.",
				null);
	}

	private static void validateDatabaseName(String database, String property) {
		try {
			MongoNamespace.checkDatabaseNameValidity(database);
		}
		catch (IllegalArgumentException ex) {
			// The value can be a whole URI in the wrong property.
			String shown = database.isEmpty() ? "" : MongoConnection.redact(database);
			throw new BootstrapPropertyException(property, "'" + shown
					+ "' is not a valid MongoDB database name: " + printable(ex) + ".", ex);
		}
	}

	@Override
	public MongoConnection resolve(TenantId tenant) {
		boolean selfHostedTenant = mode == DeploymentMode.SELF_HOST && tenant.equals(TenantId.SELF_HOST);
		if (tenant.equals(TenantId.SYSTEM) || selfHostedTenant) {
			return connection;
		}
		throw new UnsupportedOperationException("No database for tenant " + tenant + " in " + mode.propertyValue()
				+ " mode: per-tenant routing is not built yet.");
	}

}
