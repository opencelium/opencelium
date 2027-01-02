package io.opencelium.core.setup.steps;

import java.io.IOException;
import java.io.InputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Properties;
import java.util.SequencedMap;
import java.util.function.Function;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;

import io.opencelium.core.config.mongo.MongoConnection;
import io.opencelium.core.secrets.keys.RootKeyGenerator;
import io.opencelium.core.secrets.keys.StoredDataKeys;
import io.opencelium.core.setup.SetupLauncher;
import io.opencelium.core.setup.files.ConfigLocations;
import io.opencelium.core.setup.mongo.MongoDetector;
import io.opencelium.core.setup.prompt.ConsoleIo;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.fake.ScriptedConsoleIo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/// Whole runs of the setup, from the arguments of the command line to the files and the login box. Each run has 1
/// expected file in the resources with the screen, both outputs, the arguments of the start and the files that exist
/// after the run. A change of a text that a user sees changes an expected file.
///
/// The expected files have a name in `<>` for each text that is different on another machine or in another run. The
/// right border of a box is left out, because it moves with the length of a path.
@ExtendWith(LocalMongo.Cleanup.class)
class WizardRunTest {

	private static final String DATABASE_PASSWORD = "s3cr%40t";

	private static final String NO_ANSWER = "no server answers (connection refused)";

	@TempDir
	Path tmp;

	private final ScriptedConsoleIo console = new ScriptedConsoleIo();

	private final Map<String, String> environment = new HashMap<>();

	private final StringWriter out = new StringWriter();

	private final StringWriter err = new StringWriter();

	/// The longest text comes first, because 1 text can be a part of another one.
	private final SequencedMap<String, String> names = new LinkedHashMap<>();

	private final List<ServerSocket> sockets = new ArrayList<>();

	private int localMongoPort;

	private Path dataDir;

	private int port;

	private boolean adminExists;

	private Function<MongoConnection, Optional<String>> ping = connection -> Optional.empty();

	private List<String> startArguments = List.of();

	@BeforeEach
	void valuesOfThisRun() throws IOException {
		assumeTrue(Files.getFileStore(tmp).supportsFileAttributeView("posix"), "the expected files have permissions");
		var localMongo = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
		sockets.add(localMongo);
		localMongoPort = localMongo.getLocalPort();
		dataDir = tmp.resolve("data");
		try (ServerSocket socket = new ServerSocket(0)) {
			port = socket.getLocalPort();
		}
		names.put(tmp.toString(), "<dir>");
		names.put("localhost:" + localMongoPort, "<local mongodb>");
		names.put(String.valueOf(port), "<port>");
	}

	@AfterEach
	void closeTheSockets() throws IOException {
		for (ServerSocket socket : sockets) {
			socket.close();
		}
	}

	@Test
	void typedRun() throws IOException {
		String uri = LocalMongo.uriFor(WizardRunTest.class);
		names.putFirst(MongoConnection.redact(uri), "<mongodb>");
		names.putFirst(uri, "<mongodb>");
		ping = connection -> connection.redacted().contains("db.example") ? Optional.of(NO_ANSWER) : Optional.empty();
		Path file = Files.writeString(tmp.resolve("a-file"), "");
		// The data directory and the port: the help, a bad value, then a good one.
		console.type("?", file.toString(), dataDir.toString(), "?", "70000", String.valueOf(port));
		// The MongoDB menu, then the values 1 by 1: no answer of the server, the same values again, back to the menu.
		console.type("?", "9", "3", "?", "a b", "db.example", "?", "x", "27018", "?", "a.b", "oc", "?", "oc-user",
				"s3cret", "?", "admin", "?", "1", "", "", "", "", "s3cret", "", "3");
		console.type("2", "?", "db.example", uri);
		console.type("?", "1", "?", "a b", "root", "?", "x", "y", "?", "", "n", "y");

		OptionalInt exitCode = launch();

		assertThat(exitCode).isEmpty();
		assertThatTheRunIs("typed-run");
	}

	@Test
	void localServerAndTheDefaultsRun() throws IOException {
		adminExists = true;
		console.type("", String.valueOf(port), "1", "2", "?", "", dataDir.toString(), keyFile().toString(), "");

		OptionalInt exitCode = launch("setup");

		assertThat(exitCode).isEmpty();
		assertThatTheRunIs("local-server-run");
	}

	@Test
	void setupFileRun() throws IOException {
		String uri = "mongodb://oc:" + DATABASE_PASSWORD + "@db.example:27018/oc?authSource=admin";
		names.put(uri, "<mongodb uri with its database password>");
		adminExists = true;
		Path file = setupFile("""
				data-dir: %s
				port: %s
				mongo: uri
				mongo-uri: %s
				master-key: generate
				admin-username: root
				""".formatted(dataDir, port, uri));

		OptionalInt exitCode = launch("setup", "--file", file.toString(), "--batch", "--logging.level.root=INFO");

		assertThat(exitCode).isEmpty();
		assertThatTheRunIs("setup-file-run");
	}

	@Test
	void setupFileRunWithoutARequiredValue() throws IOException {
		Path file = setupFile("""
				data-dir: %s
				port: %s
				mongo: local
				master-key: file:%s
				""".formatted(dataDir, port, keyFile()));

		OptionalInt exitCode = launch("setup", "--file", file.toString(), "--batch");

		assertThat(exitCode).hasValue(1);
		assertThatTheRunIs("missing-value-run");
	}

	@Test
	void setupFileRunWithAnUnknownKey() throws IOException {
		Path file = setupFile("database: oc\n");

		OptionalInt exitCode = launch("setup", "--file", file.toString(), "--batch");

		assertThat(exitCode).hasValue(1);
		assertThatTheRunIs("unknown-key-run");
	}

	@Test
	void environmentRunWithAllVariables() throws IOException {
		environment.putAll(Map.of("OPENCELIUM_DEPLOYMENTMODE", "self-host", "OPENCELIUM_DATADIR", dataDir.toString(),
				"SERVER_PORT", String.valueOf(port), "SPRING_MONGODB_HOST", "db.example", "SPRING_MONGODB_DATABASE",
				"oc", "SPRING_MONGODB_USERNAME", "oc-user", "SPRING_MONGODB_PASSWORD", "s3cret",
				"OPENCELIUM_MASTERKEYFILE", keyFile().toString(), "PATH", "/usr/bin"));
		adminExists = true;
		console.type("y");

		OptionalInt exitCode = launch("setup");

		assertThat(exitCode).isEmpty();
		assertThatTheRunIs("environment-run");
	}

	@Test
	void environmentRunWithTheMongoDbUriAndTheMasterKey() throws IOException {
		String uri = "mongodb://oc:" + DATABASE_PASSWORD + "@db.example:27018/oc?authSource=admin";
		environment.putAll(Map.of("OC_MONGO_URI", uri, "OC_MASTER_KEY", Files.readString(keyFile()).strip()));
		previousFile("application.yml", "old: true\n");
		previousFile("opencelium.env", "OLD=true\n");
		adminExists = true;
		console.type(dataDir.toString(), String.valueOf(port), "y");

		OptionalInt exitCode = launch("setup");

		assertThat(exitCode).isEmpty();
		assertThatTheRunIs("environment-uri-run");
	}

	@Test
	void environmentRunWithAnotherDeploymentMode() throws IOException {
		environment.put("OPENCELIUM_DEPLOYMENTMODE", "cloud");

		OptionalInt exitCode = launch("setup");

		assertThat(exitCode).hasValue(1);
		assertThatTheRunIs("cloud-mode-run");
	}

	/// Port 1 is closed on each test host, so the write of the admin marker fails after the files and the master key.
	@Test
	void failedRun() throws IOException {
		previousFile("application.yml", "old: true\n");
		console.type(dataDir.toString(), String.valueOf(port), "2", "mongodb://localhost:1/opencelium", "1", "root",
				"y", "y");

		OptionalInt exitCode = launch("setup");

		assertThat(exitCode).hasValue(1);
		assertThatTheRunIs("failed-run");
	}

	@Test
	void cancelledRun() throws IOException {
		console.type(dataDir.toString(), String.valueOf(port), "1", "1", "root", "n");

		OptionalInt exitCode = launch();

		assertThat(exitCode).hasValue(0);
		assertThatTheRunIs("cancelled-run");
	}

	@Test
	void template() throws IOException {
		OptionalInt exitCode = launch("setup", "--template");

		assertThat(exitCode).hasValue(0);
		assertThatTheRunIs("template");
	}

	@Test
	void help() throws IOException {
		OptionalInt exitCode = launch("--help");

		assertThat(exitCode).hasValue(0);
		assertThatTheRunIs("help");
	}

	@Test
	void usageError() throws IOException {
		OptionalInt exitCode = launch("--file", "a.yml");

		assertThat(exitCode).hasValue(2);
		assertThatTheRunIs("usage-error");
	}

	private OptionalInt launch(String... args) {
		var locations = new ConfigLocations(tmp, tmp.resolve("etc/opencelium"));
		var standardError = new PrintWriter(err, true);
		var guard = new MasterKeyGuard(connection -> Optional.empty(), (connection, key) -> StoredDataKeys.NONE);
		List<SetupStep> steps = List.of(new DataDirStep(tmp.resolve("home/default"), tmp.resolve("home")),
				new PortStep(), new MongoStep(new MongoDetector("localhost", localMongoPort),
						connection -> ping.apply(connection)),
				new MasterKeyStep(guard, standardError::println, tmp.resolve("home")),
				new AdminStep(connection -> adminExists), new SummaryStep(locations));
		return new SetupLauncher(() -> true, environment, new Properties(), locations, steps, new Terminal(console),
				new PrintWriter(out, true), standardError).launch(args, this::start);
	}

	/// The port listens from here on, as after a real start, so that the login box shows.
	private void start(String[] arguments) {
		startArguments = List.of(arguments);
		try {
			var application = new ServerSocket();
			sockets.add(application);
			application.bind(new InetSocketAddress("localhost", port));
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}

	private Path setupFile(String content) throws IOException {
		return Files.writeString(tmp.resolve("setup-values.yml"), content);
	}

	private void previousFile(String name, String content) throws IOException {
		Path file = Files.createDirectories(tmp.resolve("config")).resolve(name);
		Files.writeString(file, content);
		Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-r--r--"));
	}

	private Path keyFile() throws IOException {
		Path file = tmp.resolve("given.key");
		if (!Files.exists(file)) {
			new RootKeyGenerator().write(file);
		}
		return file;
	}

	private void assertThatTheRunIs(String run) throws IOException {
		var text = new StringBuilder();
		section(text, "Screen", console.output());
		section(text, "Standard output", out.toString());
		section(text, "Standard error", err.toString());
		section(text, "Arguments of the start", String.join("\n", startArguments));
		for (Path file : files()) {
			String name = tmp.relativize(file) + " (" + PosixFilePermissions.toString(Files.getPosixFilePermissions(file))
					+ ")";
			section(text, name, file.toString().endsWith(".key") ? "<a master key>" : Files.readString(file));
		}

		assertThat(text.toString()).isEqualTo(expected(run));
	}

	private List<Path> files() throws IOException {
		try (Stream<Path> files = Files.walk(tmp)) {
			return files.filter(Files::isRegularFile).filter(file -> !file.endsWith("setup-values.yml"))
					.sorted(Comparator.comparing(Path::toString)).toList();
		}
	}

	private void section(StringBuilder text, String title, String content) {
		if (content.isEmpty()) {
			return;
		}
		text.append("== ").append(title).append(" ==\n");
		String named = content;
		for (Map.Entry<String, String> name : names.entrySet()) {
			named = named.replace(name.getKey(), name.getValue());
		}
		named.lines().map(WizardRunTest::withoutTheRightBorder).forEach(line -> text.append(line).append('\n'));
	}

	private static String withoutTheRightBorder(String line) {
		return line.replaceFirst("^(  \\|.*?) *\\|$", "$1").replaceFirst("^(  \\+-.*?) ?-*\\+$", "$1");
	}

	private static String expected(String run) throws IOException {
		String file = "expected/" + run + ".txt";
		try (InputStream expected = WizardRunTest.class.getResourceAsStream(file)) {
			assertThat(expected).as(file).isNotNull();
			return new String(expected.readAllBytes(), StandardCharsets.UTF_8);
		}
	}

	/// Shows what the user types and each Enter, as a terminal does, so that the expected screen has its line breaks.
	private record Terminal(ScriptedConsoleIo console) implements ConsoleIo {

		@Override
		public String readLine() {
			String line = console.readLine();
			writer().println(line == null ? "<end>" : line + "<enter>");
			return line;
		}

		@Override
		public String readLineWithoutEcho(String prompt) {
			String line = console.readLineWithoutEcho(prompt);
			writer().println("<enter>");
			return line;
		}

		@Override
		public PrintWriter writer() {
			return console.writer();
		}

		@Override
		public boolean showsColors() {
			return console.showsColors();
		}

	}

}
