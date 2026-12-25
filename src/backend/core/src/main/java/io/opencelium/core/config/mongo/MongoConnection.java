package io.opencelium.core.config.mongo;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.mongodb.ConnectionString;
import com.mongodb.MongoClientSettings;

import io.opencelium.core.config.BootstrapProperties;
import io.opencelium.core.config.TerminalText;

/**
 * Where one tenant's data lives: a connection string and the database on that server.
 *
 * @param connectionString server address, credentials and options
 * @param databaseName     database to use; may differ from the path in the connection string
 * @param source           the property the connection was configured with ({@code spring.mongodb.uri} or
 *                         {@code spring.mongodb.host}), named in error messages
 */
public record MongoConnection(ConnectionString connectionString, String databaseName, String source) {

	private static final String SRV_SCHEME = "mongodb+srv://";

	/** Scheme-like prefix (also {@code jdbc:} or a typo), then everything up to the last {@code @}. */
	private static final Pattern UP_TO_LAST_AT = Pattern.compile("^(\\s*[A-Za-z][A-Za-z0-9+.-]*:/*)?.*@",
			Pattern.DOTALL);

	/** Values of options that carry secrets: proxyPassword, authMechanismProperties (AWS session token), ... */
	private static final Pattern SECRET_OPTION = Pattern.compile(
			"(?i)([?&;](?:authMechanismProperties|[^=&;?]*(?:password|secret|token)[^=&;?]*)=)[^&;]*");

	/** At most one {@code @}, which ends the login: no {@code /} and no {@code ?} stands between the scheme and it. */
	private static final Pattern AT_SIGN_ONLY_AFTER_LOGIN = Pattern.compile("(?:[^:/?@]+://)?(?:[^/?@]*@)?[^@]*");

	/**
	 * The application name, the one option that can have a plain {@code @}: Azure Cosmos DB gives its users a URI that
	 * ends with {@code appName=@server@}. So a password that is not URL-encoded and has the text {@code ?appName=} is
	 * not found.
	 */
	private static final Pattern APPLICATION_NAME = Pattern.compile("(?i)([?&;]appName=)[^&;]*");

	private static final Pattern SCHEME = Pattern.compile("^[^:/?@]+://");

	/** A host name or an IPv4 address, an IPv6 address in brackets with an optional zone, or the path of a socket. */
	private static final String HOST = "(?:[^:/?#@%\\[\\],]+|\\[[0-9A-Fa-f:.]+(?:%[^\\]/?@]*)?]"
			+ "|%2[Ff][^:/?@,]*\\.sock)";

	/** The {@code *+} never steps back, so a long list of hosts does not use up the stack. */
	private static final String HOSTS = HOST + "(?::\\d{1,5})?(?:," + HOST + "(?::\\d{1,5})?)*+";

	private static final String DATABASE_AND_OPTIONS = "(?:/[^/?@]*)?(?:\\?[^@]*)?";

	private static final Pattern HOST_LIST = Pattern.compile(HOSTS);

	private static final Pattern ADDRESS = Pattern.compile(HOSTS + DATABASE_AND_OPTIONS);

	private static final Pattern SRV_ADDRESS = Pattern.compile(HOST + DATABASE_AND_OPTIONS);

	public MongoConnection {
		Objects.requireNonNull(connectionString, "connectionString");
		Objects.requireNonNull(databaseName, "databaseName");
		Objects.requireNonNull(source, "source");
	}

	/** A connection configured through {@code spring.mongodb.uri}. */
	public MongoConnection(ConnectionString connectionString, String databaseName) {
		this(connectionString, databaseName, BootstrapProperties.MONGODB_URI);
	}

	/**
	 * The connection string without secrets, rebuilt from the parsed parts: the password becomes {@code ****} and so do
	 * secret option values, and a control character becomes {@code ?}. Safe for logs and error messages.
	 */
	public String redacted() {
		String raw = connectionString.getConnectionString();
		if (hasMisplacedAtSign(raw) || !hasValidAddress(raw)) {
			return maskUnparsed(raw);
		}
		var shown = new StringBuilder(connectionString.isSrvProtocol() ? "mongodb+srv://" : "mongodb://");
		if (connectionString.getUsername() != null) {
			shown.append(URLEncoder.encode(connectionString.getUsername(), StandardCharsets.UTF_8).replace("+", "%20"))
					.append(connectionString.getPassword() != null ? ":****@" : "@");
		}
		shown.append(String.join(",", connectionString.getHosts()));
		String options = raw.contains("?") ? SECRET_OPTION.matcher(raw.substring(raw.indexOf('?'))).replaceAll("$1****")
				: "";
		if (connectionString.getDatabase() != null) {
			shown.append('/').append(connectionString.getDatabase());
		}
		else if (!options.isEmpty()) {
			shown.append('/');
		}
		return TerminalText.printable(shown.append(options).toString());
	}

	/**
	 * {@code uri} without secrets, as {@link #redacted()} shows it, for a URI that has no connection yet, for example
	 * on a screen of the setup wizard. A URI that the driver cannot parse is masked as {@link #maskUnparsed} says. Two
	 * kinds of URI are masked so without a parse: a {@code mongodb+srv} URI, because the driver then reads the DNS of
	 * its host, and a screen line must not wait for the network or fail with it; and a URI that the driver would
	 * misread, because the driver logs the options that it does not know, which can be a part of the password.
	 */
	public static String redact(String uri) {
		if (isSrv(uri) || hasMisplacedAtSign(uri) || !hasValidAddress(uri)) {
			return maskUnparsed(uri);
		}
		try {
			return new MongoConnection(new ConnectionString(uri), StaticMongoConnectionResolver.DEFAULT_DATABASE)
					.redacted();
		}
		catch (IllegalArgumentException ex) {
			return maskUnparsed(uri);
		}
	}

	/**
	 * Whether {@code uri} has an {@code @} that does not end the login and is not in the application name. Then the
	 * parts that the driver reads can be parts of a password that is not URL-encoded: it splits the URI at the first
	 * {@code /} or {@code ?}, so it reads {@code oc:pa@ss/word@db.example} as the password {@code pa}, the host
	 * {@code ss} and the database {@code word@db.example}.
	 */
	static boolean hasMisplacedAtSign(String uri) {
		return !AT_SIGN_ONLY_AFTER_LOGIN.matcher(maskApplicationName(uri)).matches();
	}

	/**
	 * Whether the text after the login, or after the scheme when there is no {@code @}, has the form of an address:
	 * hosts, a database and options. If not, it can be a part of a login whose {@code @} is missing or URL-encoded,
	 * which the driver would read as a host. A part of a login that has the form of an address passes, for example
	 * {@code oc:1234}: nothing tells it from a host with a port.
	 */
	static boolean hasValidAddress(String uri) {
		String masked = maskApplicationName(uri);
		String address = masked.contains("@") ? masked.substring(masked.lastIndexOf('@') + 1)
				: masked.substring(scheme(masked).length());
		return (isSrv(uri) ? SRV_ADDRESS : ADDRESS).matcher(address).matches();
	}

	/** Whether {@code hosts} is a list of hosts with optional ports, thus without a login. */
	static boolean isHostList(String hosts) {
		return HOST_LIST.matcher(hosts).matches();
	}

	/** {@code uri} without the application name, whose {@code @} is no sign of a login. */
	static String maskApplicationName(String uri) {
		return APPLICATION_NAME.matcher(uri).replaceAll("$1****");
	}

	/** The scheme with its {@code ://}; empty when {@code uri} has none. */
	private static String scheme(String uri) {
		Matcher scheme = SCHEME.matcher(uri);
		return scheme.find() ? scheme.group() : "";
	}

	private static boolean isSrv(String uri) {
		return uri.strip().regionMatches(true, 0, SRV_SCHEME, 0, SRV_SCHEME.length());
	}

	/**
	 * Masks input that the driver cannot parse or would misread: the application name, everything up to the last other
	 * {@code @} and secret option values, or everything after the scheme when the rest does not have the form of an
	 * address. Over-masks on purpose; a garbled address in an error is acceptable, a leaked password is not. A control
	 * character shows as {@code ?}, because the text reaches a terminal in the start error.
	 */
	static String maskUnparsed(String uri) {
		if (!hasValidAddress(uri)) {
			return TerminalText.printable(scheme(uri) + "****");
		}
		// What looks like a secret option can be a part of the password, so its '@' stays for the second step.
		String optionsMasked = SECRET_OPTION.matcher(maskApplicationName(uri)).replaceAll(option -> Matcher
				.quoteReplacement(option.group(1) + (option.group().contains("@") ? "****@" : "****")));
		return TerminalText.printable(UP_TO_LAST_AT.matcher(optionsMasked).replaceFirst("$1****@"));
	}

	/** Whether the input may contain a secret, so that parser messages quoting parts of it must not be shown. */
	static boolean mayContainSecret(String uri) {
		return uri.contains("@") || SECRET_OPTION.matcher(uri).find();
	}

	/**
	 * Connections with equal keys can share one {@code MongoClient}. The key is the driver's own parsed settings, so
	 * {@code db.example} equals {@code db.example:27017} and option order does not matter; the database path is not
	 * part of it, except where it is the credential's source.
	 */
	MongoClientSettings clusterKey() {
		return MongoClientSettings.builder().applyConnectionString(connectionString).build();
	}

	/**
	 * Whether both connections reach the same database: equal driver settings, as for {@link #clusterKey()}, and the
	 * same database name. Thus a URI and the host-style properties of 1 server, or 2 URIs that differ only in the
	 * default port or the option order, give the same database.
	 */
	public boolean sameDatabase(MongoConnection other) {
		return databaseName.equals(other.databaseName) && clusterKey().equals(other.clusterKey());
	}

	/** Redacted: {@link ConnectionString#toString()} would print the password. */
	@Override
	public String toString() {
		return "MongoConnection[" + redacted() + ", database=" + databaseName + ", source=" + source + "]";
	}

}
