package io.opencelium.core.config.mongo;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.mongodb.ConnectionString;
import com.mongodb.MongoClientSettings;

import io.opencelium.common.text.TerminalText;
import io.opencelium.core.config.BootstrapProperties;

public record MongoConnection(ConnectionString connectionString, String databaseName, String source) {

	private static final String SRV_SCHEME = "mongodb+srv://";

	private static final Pattern UP_TO_LAST_AT = Pattern.compile("^(\\s*[A-Za-z][A-Za-z0-9+.-]*:/*)?.*@",
			Pattern.DOTALL);

	/** {@code authMechanismProperties} can hold the session token of AWS. */
	private static final Pattern SECRET_OPTION = Pattern.compile(
			"(?i)([?&;](?:authMechanismProperties|[^=&;?]*(?:password|secret|token)[^=&;?]*)=)[^&;]*");

	private static final Pattern AT_SIGN_ONLY_AFTER_LOGIN = Pattern.compile("(?:[^:/?@]+://)?(?:[^/?@]*@)?[^@]*");

	/**
	 * The one option that can have a plain {@code @}: the URI of Azure Cosmos DB ends with {@code appName=@server@}. So
	 * a password such as {@code 1234?appName=x} that is not URL-encoded passes each check.
	 */
	private static final Pattern APPLICATION_NAME = Pattern.compile("(?i)([?&;]appName=)[^&;]*");

	private static final Pattern SCHEME = Pattern.compile("^[^:/?@]+://");

	private static final String HOST = "(?:[^:/?#@%\\[\\],]+|\\[[0-9A-Fa-f:.]+(?:%[^\\]/?@]*)?]"
			+ "|%2[Ff][^:/?@,]*\\.sock)";

	/** The {@code *+} never steps back, so that a long list of hosts does not use up the stack. */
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

	public MongoConnection(ConnectionString connectionString, String databaseName) {
		this(connectionString, databaseName, BootstrapProperties.MONGODB_URI);
	}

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
	 * The driver must not parse each URI: for {@code mongodb+srv} it reads the DNS of the host, and it logs the options
	 * that it does not know, which can be a part of a password.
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
	 * The driver splits the URI at the first {@code /} or {@code ?}: with {@code oc:pa@ss/word@db.example}, it reads
	 * the host {@code ss} and the database {@code word@db}, so an error would show a part of the password.
	 */
	static boolean hasMisplacedAtSign(String uri) {
		return !AT_SIGN_ONLY_AFTER_LOGIN.matcher(maskApplicationName(uri)).matches();
	}

	/**
	 * Without this form, the text can be a part of a login whose {@code @} is missing, which the driver would read as a
	 * host. A part such as {@code oc:1234} passes: nothing tells it from a host with a port.
	 */
	static boolean hasValidAddress(String uri) {
		String masked = maskApplicationName(uri);
		String address = masked.contains("@") ? masked.substring(masked.lastIndexOf('@') + 1)
				: masked.substring(scheme(masked).length());
		return (isSrv(uri) ? SRV_ADDRESS : ADDRESS).matcher(address).matches();
	}

	static boolean isHostList(String hosts) {
		return HOST_LIST.matcher(hosts).matches();
	}

	static String maskApplicationName(String uri) {
		return APPLICATION_NAME.matcher(uri).replaceAll("$1****");
	}

	private static String scheme(String uri) {
		Matcher scheme = SCHEME.matcher(uri);
		return scheme.find() ? scheme.group() : "";
	}

	private static boolean isSrv(String uri) {
		return uri.strip().regionMatches(true, 0, SRV_SCHEME, 0, SRV_SCHEME.length());
	}

	/** Masks too much on purpose: an address that nobody can read is acceptable, a password that leaks is not. */
	static String maskUnparsed(String uri) {
		if (!hasValidAddress(uri)) {
			return TerminalText.printable(scheme(uri) + "****");
		}
		// What looks like a secret option can be a part of the password, so its '@' stays for the second step.
		String optionsMasked = SECRET_OPTION.matcher(maskApplicationName(uri)).replaceAll(option -> Matcher
				.quoteReplacement(option.group(1) + (option.group().contains("@") ? "****@" : "****")));
		return TerminalText.printable(UP_TO_LAST_AT.matcher(optionsMasked).replaceFirst("$1****@"));
	}

	static boolean mayContainSecret(String uri) {
		return uri.contains("@") || SECRET_OPTION.matcher(uri).find();
	}

	MongoClientSettings clusterKey() {
		return MongoClientSettings.builder().applyConnectionString(connectionString).build();
	}

	public boolean sameDatabase(MongoConnection other) {
		return databaseName.equals(other.databaseName) && clusterKey().equals(other.clusterKey());
	}

	/** {@link ConnectionString#toString()} would show the password. */
	@Override
	public String toString() {
		return "MongoConnection[" + redacted() + ", database=" + databaseName + ", source=" + source + "]";
	}

}
