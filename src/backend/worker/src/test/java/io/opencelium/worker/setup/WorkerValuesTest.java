package io.opencelium.worker.setup;

import java.io.IOException;
import java.net.InetAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.OptionalInt;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.EnumerablePropertySource;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.FileSystemResource;

import io.opencelium.execution.testsupport.fixture.TestCa;
import io.opencelium.startup.DataDirDefaults;
import io.opencelium.startup.EnvFileReader;
import io.opencelium.startup.setup.files.ConfigLocations;
import io.opencelium.startup.setup.values.SetupProperty;
import io.opencelium.startup.setup.values.SetupValue;
import io.opencelium.worker.testsupport.WorkerSetupRun;

import static org.assertj.core.api.Assertions.assertThat;

/// Each value that the setup of a worker describes is in the template, in the summary and in the files. The broker password
/// has no key in the template. A new value without a row in this test fails it.
class WorkerValuesTest {

	private static final String PLACEHOLDER = "${OC_BROKER_PASSWORD}";

	@TempDir
	static Path companyDirectory;

	private static Path caCertificateFile;

	@TempDir
	Path tmp;

	private final String password = "Pw-" + UUID.randomUUID();

	private WorkerSetupRun setup;

	/// The key and the answer in the setup file, the property and its text in application.yml, and the text in the summary.
	private record Row(String key, String answer, String property, String text, String shown) {

		Row(String key, String answer, String property) {
			this(key, answer, property, answer, answer);
		}

	}

	@BeforeAll
	static void makeTheCaCertificateOfTheCompany() throws IOException {
		caCertificateFile = Files.writeString(companyDirectory.resolve("company-ca.pem"),
				new TestCa(companyDirectory).certificate());
	}

	@BeforeEach
	void aTerminal() {
		setup = new WorkerSetupRun(tmp);
	}

	@Test
	void descriptionsHaveEachKeyOfTheSetupFile() {
		assertThat(descriptions()).filteredOn(value -> !isSecret(value))
			.extracting(SetupValue::key)
			.containsExactlyInAnyOrderElementsOf(rows().stream().map(Row::key).toList());
	}

	@Test
	void templateHasEachValueWithItsHelpAndItsDefaultAndNoBrokerPassword() throws IOException {
		OptionalInt exitCode = setup.launch("setup", "--template");

		String template = setup.standardOutput();
		assertThat(exitCode).hasValue(0);
		assertThat(keysIn(template)).containsExactlyInAnyOrderElementsOf(rows().stream().map(Row::key).toList());
		assertThat(descriptions()).filteredOn(value -> !isSecret(value))
			.allSatisfy(value -> assertThat(template)
				.contains("# " + value.help().lines().findFirst().orElseThrow() + "\n"));
		assertThat(template).contains("\nworker-name: " + InetAddress.getLocalHost().getHostName() + "\n",
				"\nbroker-port: 5671\n", "\nbroker-virtual-host: /\n");
	}

	@Test
	void setupPutsEachAnswerIntoTheSummaryAndIntoTheFiles() throws IOException {
		Path setupFile = Files.writeString(tmp.resolve("worker-setup.yml"),
				rows().stream().map(row -> row.key() + ": '" + row.answer() + "'\n").collect(Collectors.joining()));
		setup.type(List.of(password, "y"));

		OptionalInt exitCode = setup.launch("setup", "--file", setupFile.toString());

		assertThat(exitCode).isEmpty();
		Map<String, String> expected = new LinkedHashMap<>(Map.of("spring.rabbitmq.password", PLACEHOLDER));
		rows().forEach(row -> expected.put(row.property(), row.text()));
		assertThat(properties()).isEqualTo(expected);
		assertThat(EnvFileReader.read(setup.envFile())).isEqualTo(Map.of("OC_BROKER_PASSWORD", password));
		assertThat(rows()).allSatisfy(row -> assertThat(summary()).contains(" " + row.shown() + " "));
		assertThat(summary().lines().filter(line -> line.toLowerCase(Locale.ROOT).contains("password"))).singleElement()
			.asString()
			.contains(" *** ");
		assertThat(setup.screen()).doesNotContain(password);
	}

	@Test
	void setupTakesEachDefaultWhenTheUserPressesEnter() throws IOException {
		setup.type(List.of("", "", "rabbit.internal", "", "", "", "", "oc-worker", password, ""));

		OptionalInt exitCode = setup.launch();

		assertThat(exitCode).isEmpty();
		// Without the property of the CA certificate file: the worker then uses the CA certificates of Java.
		assertThat(properties()).isEqualTo(Map.of("opencelium.worker.name", InetAddress.getLocalHost().getHostName(),
				"opencelium.data-dir",
				DataDirDefaults.forThisHost(Path.of("/var/lib/opencelium-worker")).resolve().toString(),
				"spring.rabbitmq.host", "rabbit.internal", "spring.rabbitmq.ssl.enabled", "true", "spring.rabbitmq.port",
				"5671", "spring.rabbitmq.virtual-host", "/", "spring.rabbitmq.username", "oc-worker",
				"spring.rabbitmq.password", PLACEHOLDER));
	}

	@Test
	void setupAsksNoCaCertificateFileAndTakesPort5672WhenTlsIsOff() throws IOException {
		setup.type(List.of("worker-1", dataDir(), "rabbit.internal", "n", "", "oc", "oc-worker", password, "y"));

		OptionalInt exitCode = setup.launch();

		assertThat(exitCode).isEmpty();
		assertThat(properties()).isEqualTo(Map.of("opencelium.worker.name", "worker-1", "opencelium.data-dir", dataDir(),
				"spring.rabbitmq.host", "rabbit.internal", "spring.rabbitmq.ssl.enabled", "false", "spring.rabbitmq.port",
				"5672", "spring.rabbitmq.virtual-host", "oc", "spring.rabbitmq.username", "oc-worker",
				"spring.rabbitmq.password", PLACEHOLDER));
		assertThat(summary()).contains(" no ").doesNotContain("false");
	}

	/// The problems are the texts of the start, which uses the same checks. The host and the broker username have no default.
	@Test
	void setupNamesTheProblemAndAsksAgainWhenAnAnswerIsBad() throws IOException {
		Path file = Files.createFile(tmp.resolve("file"));
		Path absent = tmp.resolve("absent.pem");
		setup.type(List.of("n".repeat(256), "worker-1", file.toString(), dataDir(), "", "rabbit internal",
				"rabbit.internal", "maybe", "yes", absent.toString(), caCertificateFile.toString(), "0", "65536", "amqps",
				"5673", "", "", "oc-worker", "", password, "y"));

		OptionalInt exitCode = setup.launch();

		assertThat(exitCode).isEmpty();
		assertThat(setup.screen()).containsSubsequence("must have 1 to 255 characters",
				file + " is a file, not a directory.", "is not a host name or an IP address.", "cannot be read",
				"is not a number from 1 to 65535.",
				"is not a number from 1 to 65535.", "cannot be empty.", "Write the files?");
		assertThat(properties()).containsEntry("opencelium.worker.name", "worker-1")
			.containsEntry("opencelium.data-dir", dataDir())
			.containsEntry("spring.rabbitmq.host", "rabbit.internal")
			.containsEntry("spring.rabbitmq.ssl.enabled", "true")
			.containsEntry("opencelium.worker.broker-ca-certificate-file", caCertificateFile.toString())
			.containsEntry("spring.rabbitmq.port", "5673")
			.containsEntry("spring.rabbitmq.username", "oc-worker");
	}

	@ParameterizedTest
	@ValueSource(strings = { "q", "Q", "?" })
	void setupTakesTheKeysOfTheOtherQuestionsAsTheBrokerPasswordWithoutShowingThem(String typed) {
		setup.type(List.of("worker-1", dataDir(), "rabbit.internal", "n", "", "", "oc-worker", typed, "y"));

		OptionalInt exitCode = setup.launch();

		assertThat(exitCode).isEmpty();
		assertThat(setup.hiddenAnswers()).containsExactly(typed);
		assertThat(EnvFileReader.read(setup.envFile())).isEqualTo(Map.of("OC_BROKER_PASSWORD", typed));
	}

	static Stream<Arguments> variablesOfTheBrokerPassword() {
		return Stream.of(Arguments.of("OC_BROKER_PASSWORD", Map.of("spring.rabbitmq.password", PLACEHOLDER)),
				Arguments.of("SPRING_RABBITMQ_PASSWORD", Map.of()));
	}

	/// A copy in a file would apply at a later start without the variable.
	@ParameterizedTest(name = "{0}")
	@MethodSource("variablesOfTheBrokerPassword")
	void setupAsksNothingAndCopiesNothingWhenTheEnvironmentGivesEachValue(String variableOfThePassword,
			Map<String, String> properties) throws IOException {
		Map<String, String> variables = new LinkedHashMap<>(Map.of("OPENCELIUM_WORKER_NAME", "worker-1",
				"OPENCELIUM_DATADIR", dataDir(), "SPRING_RABBITMQ_HOST", "rabbit.internal", "SPRING_RABBITMQ_SSL_ENABLED",
				"true", "OPENCELIUM_WORKER_BROKERCACERTIFICATEFILE", caCertificateFile.toString(), "SPRING_RABBITMQ_PORT",
				"5673", "SPRING_RABBITMQ_VIRTUALHOST", "oc", "SPRING_RABBITMQ_USERNAME", "oc-worker"));
		variables.put(variableOfThePassword, password);
		setup.variables(variables).type(List.of("y"));

		OptionalInt exitCode = setup.launch("setup");

		assertThat(exitCode).isEmpty();
		String firstScreen = setup.screen().substring(0, setup.screen().indexOf("Step 1 of "));
		assertThat(variables.keySet()).allSatisfy(
				variable -> assertThat(firstScreen).contains("    - " + variable + "\n"));
		assertThat(properties()).isEqualTo(properties);
		assertThat(EnvFileReader.read(setup.envFile())).isEmpty();
		assertThat(setup.hiddenAnswers()).isEmpty();
		assertThat(setup.screen()).contains("***   (from the environment: " + variableOfThePassword + ")")
			.doesNotContain(password);
	}

	/// The start stops at such a value too. It can be a password, so the message shows nothing of it.
	@ParameterizedTest
	@ValueSource(strings = { "SPRING_RABBITMQ_PASSWORD", "OC_BROKER_PASSWORD", "OPENCELIUM_WORKER_NAME" })
	void setupStopsAndNamesTheVariableWhenItsPlaceholderHasNoValue(String variable) {
		String start = "Pw-" + UUID.randomUUID();
		String end = "x" + UUID.randomUUID();
		setup.variables(Map.of(variable, start + "${" + end + "}"))
			.type(List.of("worker-1", dataDir(), "rabbit.internal", "n", "", "", "oc-worker", "y"));

		OptionalInt exitCode = setup.launch("setup");

		assertThat(exitCode).hasValue(1);
		assertThat(setup.standardError()).contains(variable);
		assertThat(setup.screen() + setup.standardOutput() + setup.standardError()).doesNotContain(start)
			.doesNotContain(end);
		assertThat(tmp).isEmptyDirectory();
		assertThat(setup.startArguments()).as("a start of the worker").isEmpty();
	}

	static Stream<Arguments> badVariablesOfTheCaCertificateFile() {
		return Stream.of(Arguments.of("an empty text with TLS", "true", ""),
				Arguments.of("a file that does not exist, without TLS", "false", "absent-ca.pem"));
	}

	/// The start reads the file with and without TLS, and it takes an empty text as a path.
	@ParameterizedTest(name = "{0}")
	@MethodSource("badVariablesOfTheCaCertificateFile")
	void setupStopsAndNamesTheVariableWhenTheStartRefusesItsCaCertificateFile(String file, String tls, String text)
			throws IOException {
		setup.variables(Map.of("OPENCELIUM_WORKER_BROKERCACERTIFICATEFILE", text, "SPRING_RABBITMQ_SSL_ENABLED", tls))
			.type(List.of("worker-1", dataDir(), "rabbit.internal", "", "", "oc-worker", password, "y"));

		OptionalInt exitCode = setup.launch("setup");

		assertThat(exitCode).hasValue(1);
		assertThat(setup.standardError()).contains("OPENCELIUM_WORKER_BROKERCACERTIFICATEFILE");
		assertThat(tmp).isEmptyDirectory();
		assertThat(setup.startArguments()).as("a start of the worker").isEmpty();
	}

	/// The answers have characters to which YAML gives a meaning.
	private List<Row> rows() {
		return List.of(new Row("worker-name", "Worker #1: a", "opencelium.worker.name"),
				new Row("data-dir", tmp.resolve("oc #1: data").toString(), "opencelium.data-dir"),
				new Row("broker-host", "rabbit.internal", "spring.rabbitmq.host"),
				new Row("broker-tls", "yes", "spring.rabbitmq.ssl.enabled", "true", "yes"),
				new Row("broker-ca-certificate-file", caCertificateFile.toString(),
						"opencelium.worker.broker-ca-certificate-file"),
				new Row("broker-port", "5673", "spring.rabbitmq.port"),
				new Row("broker-virtual-host", "oc #1: host", "spring.rabbitmq.virtual-host"),
				new Row("broker-username", "oc #1: worker", "spring.rabbitmq.username"));
	}

	private List<SetupValue<?>> descriptions() {
		var application = new WorkerSetup(new ConfigLocations(tmp, tmp.resolve("etc/opencelium-worker")));
		return application.steps().stream().<SetupValue<?>>flatMap(step -> step.values().stream()).toList();
	}

	private static boolean isSecret(SetupValue<?> value) {
		return value.property().flatMap(SetupProperty::secretVariable).isPresent();
	}

	private static List<String> keysIn(String template) {
		return template.lines()
			.filter(line -> !line.isBlank() && !line.startsWith("#"))
			.map(line -> line.substring(0, line.indexOf(':')))
			.toList();
	}

	private String summary() {
		return setup.screen()
			.substring(setup.screen().indexOf("Your answers"), setup.screen().indexOf("Files to write"));
	}

	private String dataDir() {
		return tmp.resolve("data").toString();
	}

	/// The properties of application.yml as Spring Boot loads them, with each placeholder as it is in the file.
	private Map<String, String> properties() throws IOException {
		Map<String, String> properties = new LinkedHashMap<>();
		for (PropertySource<?> source : new YamlPropertySourceLoader().load("application.yml",
				new FileSystemResource(setup.ymlFile()))) {
			for (String name : ((EnumerablePropertySource<?>) source).getPropertyNames()) {
				properties.put(name, String.valueOf(source.getProperty(name)));
			}
		}
		// Spring Boot gives the {} of a file without a value as a property without a name.
		properties.remove(null);
		return properties;
	}

}
