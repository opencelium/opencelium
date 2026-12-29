package io.opencelium.core.setup;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.SequencedMap;
import java.util.function.Consumer;
import java.util.function.IntPredicate;

import io.opencelium.core.config.DeploymentMode;
import io.opencelium.core.config.OpenCeliumProperties;
import io.opencelium.core.setup.exit.SetupCancelledException;
import io.opencelium.core.setup.exit.SetupFailedException;
import io.opencelium.core.setup.files.ConfigLocations;
import io.opencelium.core.setup.files.FilePlan;
import io.opencelium.core.setup.files.FilePlanWriter;
import io.opencelium.core.setup.files.SetupWriteException;
import io.opencelium.core.setup.prompt.Prompter;
import io.opencelium.core.setup.steps.AdminStep;
import io.opencelium.core.setup.steps.DataDirStep;
import io.opencelium.core.setup.steps.MasterKeyStep;
import io.opencelium.core.setup.steps.MongoStep;
import io.opencelium.core.setup.steps.PortStep;
import io.opencelium.core.setup.steps.SetupContext;
import io.opencelium.core.setup.steps.SetupStep;
import io.opencelium.core.setup.steps.SummaryStep;
import io.opencelium.core.setup.values.ValueSource;

public final class Wizard {

	private static final String SKIPPED = " (skipped)";

	private static final String HOST = "localhost";

	private static final Duration PROBE_TIMEOUT = Duration.ofMillis(500);

	private final Prompter prompter;

	private final ValueSource values;

	private final List<SetupStep> steps;

	private final Consumer<SequencedMap<String, String>> start;

	private final Optional<String> version;

	private final IntPredicate portListens;

	private volatile boolean written;

	public Wizard(Prompter prompter, ValueSource values, List<SetupStep> steps,
			Consumer<SequencedMap<String, String>> start, Optional<String> version) {
		this(prompter, values, steps, start, version, Wizard::portListensOnThisHost);
	}

	public Wizard(Prompter prompter, ValueSource values, List<SetupStep> steps,
			Consumer<SequencedMap<String, String>> start, Optional<String> version, IntPredicate portListens) {
		this.prompter = Objects.requireNonNull(prompter, "prompter");
		this.values = Objects.requireNonNull(values, "values");
		this.steps = List.copyOf(steps);
		this.start = Objects.requireNonNull(start, "start");
		this.version = Objects.requireNonNull(version, "version");
		this.portListens = Objects.requireNonNull(portListens, "portListens");
	}

	public static List<SetupStep> standardSteps(ConfigLocations locations) {
		return List.of(new DataDirStep(), new PortStep(), new MongoStep(), new MasterKeyStep(), new AdminStep(),
				new SummaryStep(locations));
	}

	public static Optional<String> versionFromManifest() {
		return Optional.ofNullable(Wizard.class.getPackage().getImplementationVersion());
	}

	public OptionalInt run(String reason) {
		written = false;
		printBanner(reason);
		printVariables();
		requireSelfHost();
		SetupContext context = new SetupContext(values);
		try {
			for (int i = 0; i < steps.size(); i++) {
				SetupStep step = steps.get(i);
				boolean applicable = step.applicable(context);
				prompter.step(i + 1, steps.size(), applicable ? step.name() : step.name() + SKIPPED);
				if (applicable) {
					step.run(context, prompter);
				}
			}
		}
		catch (SetupCancelledException ex) {
			prompter.print("");
			prompter.info(ex.getMessage());
			return OptionalInt.of(0);
		}
		FilePlan plan = context.filePlan();
		if (plan.isEmpty()) {
			return OptionalInt.of(0);
		}
		try {
			// Written from the moment the files are in place: a Ctrl+C at a question of an action leaves them there.
			new FilePlanWriter(prompter::info).write(plan, () -> written = true);
		}
		catch (SetupWriteException ex) {
			written = false;
			throw SetupFailedException.failure(ex.getMessage(), ex.rollbackReport());
		}
		catch (SetupCancelledException ex) {
			written = false;
			prompter.print("");
			prompter.info(ex.getMessage());
			return OptionalInt.of(0);
		}
		prompter.print("");
		prompter.success("Configuration written to " + plan.files().getFirst().path().getParent());
		prompter.progress("Starting OpenCelium...");
		prompter.print("");
		// This process does not have the entries of the new env file in its environment.
		start.accept(context.environment());
		printLogin(context);
		return OptionalInt.empty();
	}

	public boolean hasWritten() {
		return written;
	}

	/** Through the prompter only, never through a logger: the box shows the first admin password. */
	private void printLogin(SetupContext context) {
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

	private void printBanner(String reason) {
		prompter.print("");
		prompter.title("OpenCelium setup" + version.map(v -> " (" + v + ")").orElse(""));
		String opening = sentence(reason) + " Let's set up OpenCelium.";
		if (values.batch()) {
			prompter.info(opening);
		}
		else {
			prompter.info(opening, "Press Enter to accept the value in [brackets]. Type ? for help, q to quit.");
		}
	}

	private void printVariables() {
		List<String> names = values.environment().names();
		if (!names.isEmpty()) {
			prompter.print("");
			prompter.list("Values from the environment, not asked", names);
		}
	}

	private void requireSelfHost() {
		values.environment().value(OpenCeliumProperties.DEPLOYMENT_MODE).ifPresent(mode -> {
			if (DeploymentMode.parse(mode.text()).filter(SetupContext.DEPLOYMENT_MODE::equals).isEmpty()) {
				String selfHost = SetupContext.DEPLOYMENT_MODE.propertyValue();
				throw SetupFailedException.failure(mode.variable() + " in the environment gives a deployment mode"
						+ " other than " + selfHost + ", and the setup installs the " + selfHost + " mode only.",
						"Remove the variable, or set it to " + selfHost + ". A cloud installation has a hand-written"
								+ " configuration.");
			}
		});
	}

	private static String sentence(String reason) {
		return Character.toUpperCase(reason.charAt(0)) + reason.substring(1) + ".";
	}

}
