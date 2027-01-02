package io.opencelium.core.setup.steps;

import java.io.IOException;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.PropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.ByteArrayResource;

import io.opencelium.core.config.BootstrapProperties;
import io.opencelium.core.config.DeploymentMode;
import io.opencelium.core.config.OpenCeliumProperties;
import io.opencelium.core.secrets.keys.RootKeyGenerator;
import io.opencelium.core.secrets.keys.StoredDataKeys;
import io.opencelium.core.setup.mongo.MongoDetector;
import io.opencelium.startup.setup.files.ConfigLocations;
import io.opencelium.startup.setup.files.PlannedFile;
import io.opencelium.startup.setup.prompt.ConsolePrompter;
import io.opencelium.startup.setup.steps.SetupStep;
import io.opencelium.startup.setup.steps.SummaryStep;
import io.opencelium.startup.setup.values.SetupFileTemplate;
import io.opencelium.startup.setup.values.SetupProperty;
import io.opencelium.startup.setup.values.SetupValue;
import io.opencelium.startup.testsupport.fake.ScriptedConsoleIo;
import io.opencelium.startup.testsupport.fixture.ValueSources;

import static org.assertj.core.api.Assertions.assertThat;

/// Each value that the setup of core describes is in the template. Its answer is in the summary and in the files, and
/// the start reads it back. A new value without an answer in this test fails it.
class ValuesOfCoreTest {

	private static final String MONGODB_URI = "mongodb://oc:s3cret@db.example:27017/opencelium?authSource=admin";

	/// `mongo` only selects where the URI comes from, the master key has its own row, and the admin username goes into
	/// the database.
	private static final List<String> WITHOUT_PROPERTY = List.of("mongo", "master-key", "admin-username");

	@TempDir
	Path tmp;

	private final ScriptedConsoleIo console = new ScriptedConsoleIo();

	private Path keyFile;

	private Map<String, String> answers;

	private List<SetupStep<SetupContext>> steps;

	@BeforeEach
	void anAnswerForEachValue() throws IOException {
		keyFile = tmp.resolve("master.key");
		new RootKeyGenerator().write(keyFile);
		// YAML would read this path as a map with a comment.
		String dataDir = tmp.resolve("oc #1: data").toString();
		answers = Map.of("data-dir", dataDir, "port", String.valueOf(freePort()), "mongo", "uri", "mongo-uri",
				MONGODB_URI, "master-key", "file:" + keyFile, "admin-username", "root");
		var guard = new MasterKeyGuard(connection -> Optional.empty(), (connection, key) -> StoredDataKeys.NONE);
		steps = List.of(new DataDirStep(), new PortStep(),
				new MongoStep(new MongoDetector("localhost", 1), connection -> Optional.empty()),
				new MasterKeyStep(guard, line -> {
				}, tmp), new AdminStep(connection -> false),
				new SummaryStep<>(ValueSources.NAMES, new ConfigLocations(tmp, tmp.resolve("etc/opencelium"))));
	}

	@Test
	void theTemplateHasEachValueWithItsHelpAndItsDefault() {
		String template = SetupFileTemplate.render(ValueSources.NAMES, values());

		assertThat(values()).extracting(SetupValue::key).containsExactlyInAnyOrderElementsOf(answers.keySet());
		assertThat(values()).allSatisfy(value -> assertThat(template)
				.contains("# " + value.help().lines().findFirst().orElseThrow())
				.contains("\n" + value.key() + ": " + value.defaultValue()));
	}

	@Test
	void eachValueWithAPropertyIsInTheSummaryAndInTheFiles() throws IOException {
		SetupContext context = run();
		StandardEnvironment yml = loaded(context.filePlan().files().getFirst());

		assertThat(values()).filteredOn(value -> value.property().isEmpty()).extracting(SetupValue::key)
				.containsExactlyElementsOf(WITHOUT_PROPERTY);
		assertThat(values()).filteredOn(value -> value.property().isPresent()).allSatisfy(value -> {
			SetupProperty property = value.property().orElseThrow();
			String given = value.read().apply(answers.get(value.key())).toString();
			assertThat(summary()).contains(value.shown().apply(given));
			property.secretVariable().ifPresentOrElse(variable -> {
				assertThat(raw(yml, property.name())).isEqualTo("${" + variable + "}");
				assertThat(context.environment()).containsEntry(variable, given);
				assertThat(console.output()).doesNotContain(given);
			}, () -> assertThat(raw(yml, property.name())).isEqualTo(given));
		});
		assertThat(summary()).contains("the key file " + keyFile).contains("the admin 'root'");
	}

	@Test
	void theStartReadsTheWrittenFiles() throws IOException {
		SetupContext context = run();
		StandardEnvironment start = loaded(context.filePlan().files().getFirst());
		// The variable as the env file gives it to the process.
		start.getPropertySources().addFirst(new MapPropertySource("env", Map.copyOf(context.environment())));

		OpenCeliumProperties properties = OpenCeliumProperties.from(start);
		assertThat(properties.deploymentMode()).isEqualTo(DeploymentMode.SELF_HOST);
		assertThat(properties.dataDir()).isEqualTo(Path.of(answers.get("data-dir")));
		assertThat(properties.masterKeyFile()).contains(keyFile);
		assertThat(start.getProperty(BootstrapProperties.SERVER_PORT)).isEqualTo(answers.get("port"));
		assertThat(start.getProperty(BootstrapProperties.MONGODB_URI)).isEqualTo(MONGODB_URI);
	}

	private List<SetupValue<?>> values() {
		return steps.stream().<SetupValue<?>>flatMap(step -> step.values().stream()).toList();
	}

	private SetupContext run() {
		var context = new SetupContext(ValueSources.file(Path.of("setup-values.yml"), answers, true));
		var prompter = new ConsolePrompter(console);
		steps.forEach(step -> step.run(context, prompter));
		return context;
	}

	private String summary() {
		String output = console.output();
		return output.substring(output.indexOf("Your answers"));
	}

	private static String raw(StandardEnvironment yml, String property) {
		return yml.getPropertySources().stream().map(source -> source.getProperty(property))
				.filter(value -> value != null).findFirst().map(Object::toString).orElse(null);
	}

	/// As Boot loads `config/application.yml`.
	private static StandardEnvironment loaded(PlannedFile yml) throws IOException {
		List<PropertySource<?>> sources = new YamlPropertySourceLoader().load("application.yml",
				new ByteArrayResource(yml.content().getBytes(StandardCharsets.UTF_8)));
		var environment = new StandardEnvironment();
		sources.forEach(environment.getPropertySources()::addFirst);
		return environment;
	}

	private static int freePort() throws IOException {
		try (ServerSocket socket = new ServerSocket(0)) {
			return socket.getLocalPort();
		}
	}

}
