package io.opencelium.worker.setup;

import java.util.List;
import java.util.Optional;

import org.springframework.core.env.ConfigurableEnvironment;

import io.opencelium.startup.BootstrapPropertyException;
import io.opencelium.startup.setup.ConfigurationNames;
import io.opencelium.startup.setup.SetupApplication;
import io.opencelium.startup.setup.SetupLauncher;
import io.opencelium.startup.setup.files.ConfigLocations;
import io.opencelium.startup.setup.prompt.Prompter;
import io.opencelium.startup.setup.steps.SetupStep;
import io.opencelium.startup.setup.steps.SummaryStep;
import io.opencelium.startup.setup.values.EnvironmentSnapshot;
import io.opencelium.startup.setup.values.SetupNames;
import io.opencelium.startup.setup.values.SetupProperty;
import io.opencelium.startup.setup.values.ValueSource;
import io.opencelium.worker.config.BootstrapProperties;

public final class WorkerSetup implements SetupApplication<WorkerAnswers> {

	/// The version comes from the jar of the worker, so a class of the worker must give it.
	private static final SetupNames NAMES = new SetupNames("OpenCelium worker", "oc-worker.jar",
			Optional.ofNullable(WorkerSetup.class.getPackage().getImplementationVersion()));

	private static final ConfigurationNames CONFIGURATION = new ConfigurationNames(List.of(),
			List.of("opencelium.", "spring.rabbitmq."), List.of(BootstrapProperties.PASSWORD_VARIABLE),
			List.of(BootstrapProperties.PASSWORD_VARIABLE));

	private final List<SetupStep<WorkerAnswers>> steps;

	public WorkerSetup(ConfigLocations locations) {
		this.steps = List.of(new WorkerStep(), new RabbitMqStep(), new SummaryStep<>(NAMES, locations));
	}

	public static SetupLauncher<WorkerAnswers> launcher() {
		ConfigLocations locations = ConfigLocations.forThisHost(BootstrapProperties.SYSTEM_DIRECTORY);
		return SetupLauncher.forThisHost(locations, new WorkerSetup(locations));
	}

	@Override
	public SetupNames names() {
		return NAMES;
	}

	@Override
	public ConfigurationNames configuration() {
		return CONFIGURATION;
	}

	@Override
	public List<String> quietLoggers() {
		return List.of();
	}

	@Override
	public List<SetupStep<WorkerAnswers>> steps() {
		return steps;
	}

	@Override
	public WorkerAnswers newAnswers(ValueSource values) {
		return new WorkerAnswers(values);
	}

	/// The start resolves each placeholder of a value, and it reads the CA certificate file also without TLS.
	@Override
	public void checkEnvironment(EnvironmentSnapshot environment) {
		ConfigurableEnvironment placeholders = environment.asEnvironment();
		for (String variable : variables(environment)) {
			try {
				placeholders.resolveRequiredPlaceholders(environment.text(variable).orElseThrow());
			}
			// Without the cause and the text: it can be a password.
			catch (IllegalArgumentException ex) {
				throw ValueSource.badVariable(List.of(variable),
						"no variable of the environment gives its placeholder a value.");
			}
		}
		environment.value(SetupProperty.text(BootstrapProperties.CA_CERTIFICATE_FILE))
				.ifPresent(WorkerSetup::checkCaCertificates);
	}

	private static void checkCaCertificates(EnvironmentSnapshot.Value file) {
		try {
			BootstrapProperties.caCertificates(file.text());
		}
		catch (BootstrapPropertyException ex) {
			throw ValueSource.badVariable(List.of(file.variable()), ex.getMessage());
		}
	}

	/// The broker password must not be in an argument.
	@Override
	public boolean givesEnvEntriesAsArguments() {
		return false;
	}

	@Override
	public void beforeStart(WorkerAnswers answers, Prompter prompter) {
		prompter.print("");
		prompter.info("Next step: the admin adds the worker in the worker list, with this name:", answers.name());
	}

	@Override
	public void afterStart(WorkerAnswers answers, Prompter prompter) {
		// The last screen of a worker comes before its start.
	}

}
