package io.opencelium.core.setup.steps;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.regex.Pattern;

import org.apache.commons.logging.impl.NoOpLog;
import org.springframework.core.env.ConfigurableEnvironment;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.config.DefaultsEnvironmentPostProcessor;
import io.opencelium.core.config.mongo.MongoConnection;
import io.opencelium.core.config.mongo.MongoStartupPing;
import io.opencelium.core.config.mongo.StaticMongoConnectionResolver;
import io.opencelium.core.setup.mongo.MongoDetector;
import io.opencelium.core.setup.mongo.UriBuilder;
import io.opencelium.startup.BootstrapPropertyException;
import io.opencelium.startup.setup.exit.SetupCancelledException;
import io.opencelium.startup.setup.exit.SetupFailedException;
import io.opencelium.startup.setup.prompt.Choice;
import io.opencelium.startup.setup.prompt.Prompter;
import io.opencelium.startup.setup.steps.SetupStep;
import io.opencelium.startup.setup.values.EnvironmentSnapshot;
import io.opencelium.startup.setup.values.SetupValue;
import io.opencelium.startup.setup.values.ValueSource;

public final class MongoStep implements SetupStep<SetupContext> {

	public static final String PROPERTIES = "spring.mongodb";

	static final String QUESTION = "How do you want to connect OpenCelium to MongoDB?";

	static final String RETRY_QUESTION = "What now?";

	private static final String SERVER_KEY = "mongo";

	private static final String URI_KEY = "mongo-uri";

	private static final String LOCAL = "local";

	private static final String URI = "uri";

	private static final String SERVER_HELP = """
			How OpenCelium connects to MongoDB:
			  local   the server that listens on %s on this machine, without a database login
			  uri     a server that exists; mongo-uri gives its URI""";

	private static final String URI_HELP = """
			The connection URI, for example
			  mongodb://opencelium:<database password>@db.example:27017/opencelium?authSource=admin
			The path names the database; without one OpenCelium uses opencelium. authSource names the database
			that holds the database user, often admin. Give OpenCelium its own database user with the readWrite
			role on its database, not the root user. Percent-encode @ : / ? # [ ] % and the space in the
			database username and the database password. The setup pings the server before it continues.""";

	private static final String HOST_HELP = """
			The host name or the IP address of the MongoDB server, without the port, for example db.example or
			192.0.2.10. Write an IPv6 address in square brackets, for example [::1].""";

	private static final String PORT_HELP = "The port that the MongoDB server listens on; MongoDB uses 27017 when"
			+ " nothing else is set.";

	private static final String DATABASE_HELP = """
			The database that OpenCelium uses on the server; MongoDB makes it at the first write. The name can hold
			A-Z, a-z, 0-9, - and _. A database with another name needs the whole URI.""";

	private static final String USERNAME_HELP = """
			The database user that OpenCelium logs in with. Give OpenCelium its own database user with the readWrite
			role on its database, not the root user. When the brackets are empty, Enter means that the server needs
			no database login.""";

	private static final String AUTH_DATABASE_HELP = "The database that holds the database user, often admin.";

	private static final String DEFAULT_AUTH_DATABASE = "admin";

	private static final String PORT_PROBLEM = "Please enter a port number between 1 and 65535.";

	private static final Pattern HOST = Pattern.compile("[A-Za-z0-9._-]+|\\[[0-9A-Fa-f:.]+]");

	private static final Pattern PORT = Pattern.compile("[0-9]{1,5}");

	/**
	 * Narrower than the names that MongoDB permits: the name goes into the URI as typed, and each of these characters
	 * keeps its meaning there.
	 */
	private static final Pattern DATABASE_NAME = Pattern.compile("[A-Za-z0-9_-]+");

	private static final List<Choice> RETRY_URI = retry("Type the URI again", "correct the address or the database"
			+ " login", "Type the URI again; the setup pings it again.");

	private static final List<Choice> RETRY_VALUES = retry("Type the values again", "correct the address or the"
			+ " database login", "Type the values again; the last answers are the defaults, except the database"
					+ " password. The setup pings the server again.");

	private enum Server { LOCAL, URI, VALUES, EXIT }

	private enum AfterPing { USE, AGAIN, BACK }

	private final MongoDetector detector;

	private final Function<MongoConnection, Optional<String>> ping;

	public MongoStep() {
		this(new MongoDetector(), new MongoStartupPing()::check);
	}

	MongoStep(MongoDetector detector, Function<MongoConnection, Optional<String>> ping) {
		this.detector = Objects.requireNonNull(detector, "detector");
		this.ping = Objects.requireNonNull(ping, "ping");
	}

	@Override
	public String name() {
		return "MongoDB";
	}

	@Override
	public List<SetupValue<?>> values() {
		return List.of(server(servers(detector.localServerListens())), uri());
	}

	@Override
	public List<String> variables(EnvironmentSnapshot environment) {
		List<String> variables = new ArrayList<>(environment.variablesBelow(PROPERTIES));
		environment.text(SetupContext.MONGO_URI_VARIABLE)
				.ifPresent(uri -> variables.add(SetupContext.MONGO_URI_VARIABLE));
		return variables;
	}

	@Override
	public void run(SetupContext context, Prompter prompter) {
		ValueSource values = context.values();
		Optional<FromEnvironment> fromEnvironment = fromEnvironment(values.environment());
		if (fromEnvironment.isPresent()) {
			useEnvironment(fromEnvironment.get(), context, prompter);
			return;
		}
		List<Server> servers = servers(detector.localServerListens());
		Optional<String> fromFile = values.given(server(servers), prompter).flatMap(word -> word.equals(LOCAL)
				? Optional.of(detector.localUri()) : uriOption(values, prompter));
		context.setMongoUri(fromFile.orElseGet(() -> fromMenu(servers, values, prompter)));
	}

	/**
	 * The {@code SPRING_MONGODB_} variables come first: with one of them, application.yml has no MongoDB line, so
	 * {@code OC_MONGO_URI} has no effect at a start.
	 */
	private static Optional<FromEnvironment> fromEnvironment(EnvironmentSnapshot environment) {
		List<String> mongoDbVariables = environment.variablesBelow(PROPERTIES);
		if (!mongoDbVariables.isEmpty()) {
			return Optional.of(new FromEnvironment(resolve(environment, mongoDbVariables), mongoDbVariables));
		}
		return environment.text(SetupContext.MONGO_URI_VARIABLE).map(uri -> {
			List<String> variables = List.of(SetupContext.MONGO_URI_VARIABLE);
			try {
				return new FromEnvironment(StaticMongoConnectionResolver.parseUri(uri), variables);
			}
			catch (BootstrapPropertyException ex) {
				throw ValueSource.badVariable(variables, ex.getMessage());
			}
		});
	}

	private static MongoConnection resolve(EnvironmentSnapshot environment, List<String> variables) {
		ConfigurableEnvironment start = environment.asEnvironment();
		// The lines of the applied defaults are for the log of a start, not for the screen of the setup.
		var defaults = new DefaultsEnvironmentPostProcessor(destination -> new NoOpLog());
		try {
			defaults.applyDefaults(start);
			return StaticMongoConnectionResolver.from(SetupContext.DEPLOYMENT_MODE, start).resolve(TenantId.SELF_HOST);
		}
		catch (BootstrapPropertyException ex) {
			throw ValueSource.badVariable(environment.variableOf(ex.propertyName()).map(List::of).orElse(variables),
					ex.getMessage());
		}
	}

	private void useEnvironment(FromEnvironment fromEnvironment, SetupContext context, Prompter prompter) {
		MongoConnection connection = fromEnvironment.connection();
		List<String> variables = fromEnvironment.variables();
		agreeWithSetupFile(connection, variables, context.values());
		prompter.answered("MongoDB", connection.redacted(), "from the environment: " + String.join(", ", variables));
		prompter.progress("Pinging MongoDB at " + connection.redacted() + "...");
		Optional<String> cause = ping.apply(connection);
		if (cause.isPresent()) {
			throw SetupFailedException.failure("Cannot use MongoDB at " + connection.redacted() + " from "
					+ String.join(", ", variables) + ": " + cause.get() + ".", "Start MongoDB, or "
							+ ValueSource.repairOrRemove(variables));
		}
		prompter.success("MongoDB answers at " + connection.redacted());
		context.setMongoConnection(connection, variables);
	}

	private void agreeWithSetupFile(MongoConnection connection, List<String> variables, ValueSource values) {
		Optional<String> word = values.fromFile(SERVER_KEY);
		if (word.isPresent() && !word.get().equals(URI)) {
			if (!word.get().equals(LOCAL)) {
				throw values.badFileValue(SERVER_KEY, wordNotKnown(word.get()));
			}
			agree(detector.localUri(), SERVER_KEY, connection, variables, values);
			return;
		}
		values.fromFile(URI_KEY).ifPresent(uri -> agree(uri, URI_KEY, connection, variables,
				values));
	}

	private static void agree(String uri, String key, MongoConnection connection, List<String> variables,
			ValueSource values) {
		MongoConnection fromFile;
		try {
			fromFile = StaticMongoConnectionResolver.parseUri(uri);
		}
		catch (BootstrapPropertyException ex) {
			throw values.badFileValue(key, ex.getMessage());
		}
		if (!fromFile.sameDatabase(connection)) {
			throw values.different(key, variables);
		}
	}

	private static List<Server> servers(boolean localServer) {
		return localServer ? List.of(Server.LOCAL, Server.URI, Server.VALUES, Server.EXIT)
				: List.of(Server.URI, Server.VALUES, Server.EXIT);
	}

	private static List<Choice> retry(String again, String summary, String help) {
		return List.of(new Choice(again, summary, help),
				new Choice("Continue", "keep this URI", "Keep this URI. The master key step reads this database next, so"
						+ " the setup stops there while the server does not answer."),
				new Choice("Back to the menu", "choose another option", "Go back to the MongoDB menu."));
	}

	private String fromMenu(List<Server> servers, ValueSource values, Prompter prompter) {
		List<Choice> choices = servers.stream().map(this::choice).toList();
		while (true) {
			Optional<String> uri = switch (servers.get(prompter.choice(QUESTION, choices, 0))) {
				case LOCAL -> accepted(detector.localUri(), prompter);
				case URI -> uriOption(values, prompter);
				case VALUES -> valuesOption(prompter);
				case EXIT -> throw new SetupCancelledException();
			};
			if (uri.isPresent()) {
				return uri.get();
			}
		}
	}

	private Optional<String> uriOption(ValueSource values, Prompter prompter) {
		Optional<String> fromFile = values.given(uri(), prompter);
		return fromFile.isPresent() ? fromFile : accepted(askUri(prompter), prompter);
	}

	private Optional<String> valuesOption(Prompter prompter) {
		String host = MongoDetector.DEFAULT_HOST;
		String port = String.valueOf(MongoDetector.DEFAULT_PORT);
		String database = StaticMongoConnectionResolver.DEFAULT_DATABASE;
		String username = "";
		String authDatabase = DEFAULT_AUTH_DATABASE;
		while (true) {
			host = prompter.text("MongoDB host", HOST_HELP, host, MongoStep::hostProblem);
			port = prompter.text("MongoDB port", PORT_HELP, port, MongoStep::portProblem);
			database = prompter.text("Database", DATABASE_HELP, database, MongoStep::databaseNameProblem);
			username = prompter.text("Database username", USERNAME_HELP, username, answer -> Optional.empty());
			String password = "";
			if (!username.isEmpty()) {
				password = prompter.secret("Database password");
				authDatabase = prompter.text("Authentication database", AUTH_DATABASE_HELP, authDatabase,
						MongoStep::databaseNameProblem);
			}
			String uri = UriBuilder.build(host, port, database, username, password, authDatabase);
			switch (pingAndAsk(uri, RETRY_VALUES, prompter)) {
				case USE -> {
					return Optional.of(uri);
				}
				case BACK -> {
					return Optional.empty();
				}
				case AGAIN -> {
					// The next round asks the values with these answers as the defaults.
				}
			}
		}
	}

	private Optional<String> accepted(String uri, Prompter prompter) {
		String current = uri;
		while (true) {
			switch (pingAndAsk(current, RETRY_URI, prompter)) {
				case USE -> {
					return Optional.of(current);
				}
				case BACK -> {
					return Optional.empty();
				}
				case AGAIN -> current = askUri(prompter);
			}
		}
	}

	private AfterPing pingAndAsk(String uri, List<Choice> retry, Prompter prompter) {
		prompter.progress("Pinging MongoDB at " + MongoConnection.redact(uri) + "...");
		Optional<String> problem = problem(uri);
		if (problem.isEmpty()) {
			prompter.success("MongoDB answers at " + MongoConnection.redact(uri));
			return AfterPing.USE;
		}
		prompter.error(problem.get());
		return switch (prompter.choice(RETRY_QUESTION, retry, 0)) {
			case 0 -> AfterPing.AGAIN;
			case 1 -> {
				prompter.info("OpenCelium does not start until MongoDB at " + MongoConnection.redact(uri)
						+ " answers.");
				yield AfterPing.USE;
			}
			default -> AfterPing.BACK;
		};
	}

	private String askUri(Prompter prompter) {
		SetupValue<String> uri = uri();
		// Only the syntax: when the ping fails, the user gets a menu and not the same question again.
		return prompter.text(uri.question(), uri.help(), uri.defaultValue(), MongoStep::syntax);
	}

	private Optional<String> checkWord(String word) {
		return switch (word) {
			case LOCAL -> problem(detector.localUri());
			case URI -> Optional.empty();
			default -> Optional.of(wordNotKnown(word));
		};
	}

	/** Masked: a URI that a user gives here by mistake can hold a database password. */
	private static String wordNotKnown(String word) {
		return "'" + MongoConnection.redact(word) + "' is not one of: " + LOCAL + ", " + URI + ".";
	}

	/** Masked: a URI that a user gives here by mistake can hold a database password. */
	private static Optional<String> hostProblem(String host) {
		return HOST.matcher(host).matches() ? Optional.empty()
				: Optional.of("'" + MongoConnection.redact(host) + "' is not a host name or an IP address. The port has"
						+ " its own question, and an IPv6 address needs square brackets.");
	}

	private static Optional<String> portProblem(String port) {
		if (PORT.matcher(port).matches()) {
			int number = Integer.parseInt(port);
			if (number >= 1 && number <= 65535) {
				return Optional.empty();
			}
		}
		return Optional.of(PORT_PROBLEM);
	}

	/** Masked: a URI that a user gives here by mistake can hold a database password. */
	private static Optional<String> databaseNameProblem(String name) {
		return DATABASE_NAME.matcher(name).matches() ? Optional.empty()
				: Optional.of("'" + MongoConnection.redact(name) + "' is not a database name here: use A-Z, a-z, 0-9,"
						+ " - and _ only.");
	}

	private static Optional<String> syntax(String uri) {
		try {
			StaticMongoConnectionResolver.parseUri(uri);
			return Optional.empty();
		}
		catch (BootstrapPropertyException ex) {
			return Optional.of(ex.getMessage());
		}
	}

	private Optional<String> problem(String uri) {
		MongoConnection connection;
		try {
			// Each parse of a mongodb+srv URI reads DNS, so it can fail here after an earlier parse passed.
			connection = StaticMongoConnectionResolver.parseUri(uri);
		}
		catch (BootstrapPropertyException ex) {
			return Optional.of(ex.getMessage());
		}
		return ping.apply(connection).map(cause -> "Cannot use MongoDB at " + connection.redacted() + ": " + cause
				+ ".");
	}

	private SetupValue<String> server(List<Server> servers) {
		String defaultWord = servers.getFirst() == Server.LOCAL ? LOCAL : URI;
		return SetupValue.of(SERVER_KEY, "MongoDB", SERVER_HELP.formatted(detector.address()), defaultWord,
				this::checkWord, Function.identity());
	}

	private SetupValue<String> uri() {
		return SetupValue.of(URI_KEY, "MongoDB URI", URI_HELP, detector.localUri(),
				value -> syntax(value).or(() -> problem(value)), Function.<String>identity())
				.masked(MongoConnection::redact).property(SetupContext.MONGODB_URI);
	}

	private record FromEnvironment(MongoConnection connection, List<String> variables) {

		FromEnvironment {
			Objects.requireNonNull(connection, "connection");
			variables = List.copyOf(variables);
		}

	}

	private Choice choice(Server server) {
		return switch (server) {
			case LOCAL -> new Choice("Local MongoDB", "the server at " + detector.address() + ", no database login",
					"Use the MongoDB that listens on " + detector.address() + " on this machine, database opencelium,"
							+ " without a database login.");
			case URI -> new Choice("MongoDB URI", "type the whole URI with the database login", "Type the"
					+ " connection URI of a MongoDB server that exists, with its database login. The setup pings it"
					+ " before it continues.");
			case VALUES -> new Choice("Step by step", "type the host, the port, the database and the database login",
					"Type the host, the port, the database and the database login of a MongoDB server that exists, one"
							+ " by one. The setup builds the URI from them and pings the server before it continues.");
			case EXIT -> new Choice("Exit", "end the setup; nothing is written", "End the setup; nothing is written."
					+ " Start MongoDB, then run the setup again.");
		};
	}

}
