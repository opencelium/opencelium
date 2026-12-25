package io.opencelium.core.config.mongo;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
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

	/** The text between the scheme and the first {@code /} or {@code ?}: the hosts, when there is no login. */
	private static final Pattern ADDRESS = Pattern.compile("^[^:/?]+://([^/?]*)");

	/** A name, an IPv4 address or an IPv6 address in brackets, with an optional port. */
	private static final Pattern HOST_AND_PORT = Pattern.compile("(?:\\[[^\\]]*]|[^:]*)(?::\\d{1,5})?");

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
		if (hasMisplacedAtSign(raw)) {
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
	 * on a screen of the setup wizard. A URI that the driver cannot parse is masked up to its last {@code @}. Two kinds
	 * of URI are masked so without a parse: a {@code mongodb+srv} URI, because the driver then reads the DNS of its
	 * host, and a screen line must not wait for the network or fail with it; and a URI that the driver would misread,
	 * because the driver logs the options that it does not know, which can be a part of the password.
	 */
	public static String redact(String uri) {
		if (isSrv(uri) || hasMisplacedAtSign(uri) || hasLoginWithoutAtSign(uri)) {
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
	 * Whether {@code uri} has an {@code @} that does not end the login. Then the parts that the driver reads can be
	 * parts of a password that is not URL-encoded: it splits the URI at the first {@code /} or {@code ?}, so it reads
	 * {@code oc:pa@ss/word@db.example} as the password {@code pa}, the host {@code ss} and the database
	 * {@code word@db.example}.
	 */
	static boolean hasMisplacedAtSign(String uri) {
		return !AT_SIGN_ONLY_AFTER_LOGIN.matcher(uri).matches();
	}

	/**
	 * Whether {@code uri} has no {@code @}, and the text after the scheme is no list of hosts: a port that is not a
	 * number, a port of a {@code mongodb+srv} host, or an encoded {@code @}. The text can then be a login whose
	 * {@code @} is missing or encoded too. A user name with a password of 1 to 5 digits looks the same as a host with
	 * a port, so this method cannot find it.
	 */
	static boolean hasLoginWithoutAtSign(String uri) {
		Matcher address = ADDRESS.matcher(uri);
		if (uri.contains("@") || !address.find()) {
			return false;
		}
		String hosts = address.group(1);
		return hosts.contains("%40") || isSrv(uri) && hosts.contains(":")
				|| Arrays.stream(hosts.split(",")).anyMatch(host -> !HOST_AND_PORT.matcher(host).matches());
	}

	private static boolean isSrv(String uri) {
		return uri.strip().regionMatches(true, 0, SRV_SCHEME, 0, SRV_SCHEME.length());
	}

	/**
	 * Masks input that the driver cannot parse or would misread: everything up to the last {@code @} and secret option
	 * values, or everything after the scheme when a login has no {@code @} that shows where it ends. Over-masks on
	 * purpose; a garbled address in an error is acceptable, a leaked password is not. A control character shows as
	 * {@code ?}, because the text reaches a terminal in the start error.
	 */
	static String maskUnparsed(String uri) {
		if (hasLoginWithoutAtSign(uri)) {
			return TerminalText.printable(uri.substring(0, uri.indexOf("://")) + "://****");
		}
		// What looks like a secret option can be a part of the password, so its '@' stays for the second step.
		String optionsMasked = SECRET_OPTION.matcher(uri).replaceAll(option -> Matcher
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
