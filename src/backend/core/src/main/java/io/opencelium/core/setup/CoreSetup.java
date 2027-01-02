package io.opencelium.core.setup;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.file.Path;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.function.IntPredicate;
import java.util.stream.Stream;

import io.opencelium.core.config.BootstrapProperties;
import io.opencelium.core.config.DeploymentMode;
import io.opencelium.core.setup.steps.AdminStep;
import io.opencelium.core.setup.steps.DataDirStep;
import io.opencelium.core.setup.steps.MasterKeyStep;
import io.opencelium.core.setup.steps.MongoStep;
import io.opencelium.core.setup.steps.PortStep;
import io.opencelium.core.setup.steps.SetupContext;
import io.opencelium.startup.setup.ConfigurationNames;
import io.opencelium.startup.setup.SetupApplication;
import io.opencelium.startup.setup.SetupLauncher;
import io.opencelium.startup.setup.exit.SetupFailedException;
import io.opencelium.startup.setup.files.ConfigLocations;
import io.opencelium.startup.setup.prompt.Prompter;
import io.opencelium.startup.setup.steps.SetupStep;
import io.opencelium.startup.setup.steps.SummaryStep;
import io.opencelium.startup.setup.values.EnvironmentSnapshot;
import io.opencelium.startup.setup.values.SetupNames;
import io.opencelium.startup.setup.values.ValueSource;

public final class CoreSetup implements SetupApplication<SetupContext> {

	/// The version comes from the jar of core, so a class of core must give it.
	public static final SetupNames NAMES = new SetupNames("OpenCelium", "oc-app.jar",
			Optional.ofNullable(CoreSetup.class.getPackage().getImplementationVersion()));

	private static final Path SYSTEM_DIRECTORY = Path.of("/etc/opencelium");

	private static final ConfigurationNames CONFIGURATION = new ConfigurationNames(
			List.of(BootstrapProperties.SERVER_PORT), List.of("opencelium.", MongoStep.PROPERTIES + "."),
			List.of(SetupContext.MONGO_URI_VARIABLE));

	private static final List<String> QUIET_LOGGERS = List.of("org.mongodb.driver");

	private static final String HOST = "localhost";

	private static final Duration PROBE_TIMEOUT = Duration.ofMillis(500);

	private final List<SetupStep<SetupContext>> steps;

	private final IntPredicate portListens;

	public CoreSetup(List<SetupStep<SetupContext>> steps) {
		this(steps, CoreSetup::portListensOnThisHost);
	}

	public CoreSetup(List<SetupStep<SetupContext>> steps, IntPredicate portListens) {
		this.steps = List.copyOf(steps);
		this.portListens = Objects.requireNonNull(portListens, "portListens");
	}

	public static SetupLauncher<SetupContext> launcher() {
		ConfigLocations locations = ConfigLocations.forThisHost(SYSTEM_DIRECTORY);
		return SetupLauncher.forThisHost(locations, new CoreSetup(standardSteps(locations)));
	}

	static List<SetupStep<SetupContext>> standardSteps(ConfigLocations locations) {
		return List.of(new DataDirStep(), new PortStep(), new MongoStep(), new MasterKeyStep(), new AdminStep(),
				new SummaryStep<>(NAMES, locations));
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
		return QUIET_LOGGERS;
	}

	@Override
	public List<SetupStep<SetupContext>> steps() {
		return steps;
	}

	@Override
	public SetupContext newAnswers(ValueSource values) {
		return new SetupContext(values);
	}

	/// No step asks the deployment mode, so its variable comes last.
	@Override
	public List<String> variables(EnvironmentSnapshot environment) {
		return Stream.concat(SetupApplication.super.variables(environment).stream(),
				environment.variableOf(SetupContext.MODE.name()).stream()).toList();
	}

	@Override
	public void checkEnvironment(EnvironmentSnapshot environment) {
		environment.value(SetupContext.MODE).ifPresent(mode -> {
			if (DeploymentMode.parse(mode.text()).filter(SetupContext.DEPLOYMENT_MODE::equals).isEmpty()) {
				String selfHost = SetupContext.DEPLOYMENT_MODE.propertyValue();
				throw SetupFailedException.failure(mode.variable() + " in the environment gives a deployment mode"
						+ " other than " + selfHost + ", and the setup installs the " + selfHost + " mode only.",
						"Remove the variable, or set it to " + selfHost + ". A cloud installation has a hand-written"
								+ " configuration.");
			}
		});
	}

	/// Through the prompter only, never through a logger: the box shows the first admin password.
	@Override
	public void afterStart(SetupContext context, Prompter prompter) {
		OptionalInt port = context.port();
		if (port.isEmpty() || !portListens.test(port.getAsInt())) {
			return;
		}
		var rows = new LinkedHashMap<String, String>();
		rows.put("URL", "http://" + HOST + ":" + port.getAsInt() + SetupContext.LOGIN_PAGE);
		context.adminUsername().ifPresentOrElse(username -> {
			rows.put("Admin username", username);
			rows.put("Admin password", SetupContext.FIRST_ADMIN_PASSWORD);
		}, () -> {
			// The box has no wrap: the empty label continues the row above in the value column.
			rows.put("Admin", "exists in the database: log in with its");
			rows.put("", "username and admin password");
		});
		prompter.print("");
		prompter.box("Log in to OpenCelium", rows);
	}

	private static boolean portListensOnThisHost(int port) {
		try (var socket = new Socket()) {
			socket.connect(new InetSocketAddress(HOST, port), (int) PROBE_TIMEOUT.toMillis());
			return true;
		}
		catch (IOException ex) {
			return false;
		}
	}

}
