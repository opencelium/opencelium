package io.opencelium.startup.setup;

import java.io.Console;
import java.io.PrintWriter;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Properties;
import java.util.SequencedMap;
import java.util.TreeSet;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Predicate;

import org.springframework.boot.logging.LogLevel;
import org.springframework.boot.logging.LoggingSystem;

import io.opencelium.common.text.TerminalText;
import io.opencelium.startup.EnvFileEnvironmentPostProcessor;
import io.opencelium.startup.setup.exit.SetupCancelledException;
import io.opencelium.startup.setup.exit.SetupFailedException;
import io.opencelium.startup.setup.files.ConfigLocations;
import io.opencelium.startup.setup.prompt.ConsoleIo;
import io.opencelium.startup.setup.prompt.ConsolePrompter;
import io.opencelium.startup.setup.steps.SetupAnswers;
import io.opencelium.startup.setup.values.EnvironmentSnapshot;
import io.opencelium.startup.setup.values.SetupFile;
import io.opencelium.startup.setup.values.SetupFileTemplate;
import io.opencelium.startup.setup.values.SetupValue;
import io.opencelium.startup.setup.values.SetupValues;
import io.opencelium.startup.setup.values.ValueSource;

import io.opencelium.startup.setup.LaunchDecision.Kind;

/** Never logs: before Spring starts, the log system is not configured. The console is the only output. */
public final class SetupLauncher<A extends SetupAnswers> {

	/** Both spellings that Boot's relaxed binding accepts for the additional location. */
	private static final List<String> CONFIG_LOCATION_VARIABLES = List.of("SPRING_CONFIG_LOCATION",
			"SPRING_CONFIG_ADDITIONALLOCATION", "SPRING_CONFIG_ADDITIONAL_LOCATION", "SPRING_CONFIG_IMPORT");

	private static final String USAGE = """
			Usage: java -jar %s [setup] [--file <path>] [--template] [--batch] [--<property>=<value>...]

			Commands
			  setup                 run the setup wizard, also when a configuration exists
			  help, --help, -h      print this text

			Flags
			  -f, --file <path>     Use values from this setup file. If a required value is missing, the wizard
			                        will prompt for it. (e.g., setup --file setup-values.yml)
			  --template            Generate a template setup file containing all available keys, descriptions,
			                        and default values. (e.g., setup --template > setup-values.yml)
			  --batch               Run in non-interactive mode. Auto-confirms prompts, fails on missing
			                        values, and disables the setup wizard.
			                        (e.g., setup --file setup-values.yml --batch)
			""";

	private final BooleanSupplier terminal;

	private final Map<String, String> environment;

	private final Properties systemProperties;

	private final ConfigLocations locations;

	private final SetupApplication<A> application;

	private final ConsoleIo console;

	private final PrintWriter out;

	private final PrintWriter err;

	public SetupLauncher(BooleanSupplier terminal, Map<String, String> environment, Properties systemProperties,
			ConfigLocations locations, SetupApplication<A> application, ConsoleIo console, PrintWriter out,
			PrintWriter err) {
		this.terminal = terminal;
		this.environment = environment;
		this.systemProperties = systemProperties;
		this.locations = locations;
		this.application = application;
		this.console = console;
		this.out = out;
		this.err = err;
	}

	public static <A extends SetupAnswers> SetupLauncher<A> forThisHost(ConfigLocations locations,
			SetupApplication<A> application) {
		return new SetupLauncher<>(SetupLauncher::hasInteractiveTerminal, System.getenv(), System.getProperties(),
				locations, application, ConsoleIo.ofSystemConsole(), new PrintWriter(System.out, true),
				new PrintWriter(System.err, true));
	}

	public OptionalInt launch(String[] args, Consumer<String[]> boot) {
		LaunchDecision decision;
		try {
			decision = decide(args);
		}
		catch (SetupFailedException ex) {
			printFailure(ex);
			err.println();
			err.print(usage());
			err.flush();
			return OptionalInt.of(ex.exitCode());
		}
		if (decision.kind() == Kind.HELP) {
			out.print(usage());
			out.flush();
			return OptionalInt.of(0);
		}
		if (decision.kind() == Kind.TEMPLATE) {
			out.print(SetupFileTemplate.render(application.names(), values()));
			out.flush();
			return OptionalInt.of(0);
		}
		if (decision.kind() == Kind.WIZARD) {
			return runWizard(decision, boot);
		}
		boot.accept(decision.springArguments().toArray(String[]::new));
		return OptionalInt.empty();
	}

	public LaunchDecision decide(String... args) {
		LaunchArguments arguments = LaunchArguments.parse(args);
		List<String> springArguments = arguments.springArguments();
		if (arguments.help()) {
			return new LaunchDecision(Kind.HELP, "help was requested", false, Optional.empty(), springArguments);
		}
		if (arguments.setupFile().isPresent() && !arguments.isSetup()) {
			throw SetupFailedException.usage(LaunchArguments.FILE_FLAG + " needs the setup command: "
					+ application.names().setupCommand() + " " + LaunchArguments.FILE_FLAG + " <path>.");
		}
		if (arguments.template() && !arguments.isSetup()) {
			throw SetupFailedException.usage(LaunchArguments.TEMPLATE_FLAG + " needs the setup command: "
					+ application.names().setupCommand() + " " + LaunchArguments.TEMPLATE_FLAG + ".");
		}
		if (arguments.isSetup()) {
			rejectBootstrapProperties(springArguments);
		}
		if (arguments.template()) {
			return new LaunchDecision(Kind.TEMPLATE, "the setup file template was requested", false,
					Optional.empty(), springArguments);
		}
		boolean interactive = terminal.getAsBoolean();
		if (arguments.isSetup()) {
			return new LaunchDecision(Kind.WIZARD, "requested with " + Subcommand.SETUP.word(),
					arguments.batch() || !interactive, arguments.setupFile(), springArguments);
		}
		if (arguments.batch()) {
			return boot("the flag " + LaunchArguments.BATCH_FLAG, withSearchResult(springArguments));
		}
		if (!interactive) {
			return boot("no interactive terminal", withSearchResult(springArguments));
		}
		Optional<String> location = configLocationSetting(springArguments);
		if (location.isPresent()) {
			return boot(location.get() + " is set", springArguments);
		}
		Optional<String> bootstrap = bootstrapSetting(springArguments);
		// "docker run -it" has a terminal, but an operator who configures through the environment wants no questions.
		if (bootstrap.isPresent()) {
			return boot(bootstrap.get() + " is set", withSearchResult(springArguments));
		}
		Optional<Path> file = locations.find();
		if (file.isPresent()) {
			return boot("a configuration was found at " + file.get(), withSystemLocation(file.get(), springArguments));
		}
		return new LaunchDecision(Kind.WIZARD, "no configuration was found", false, Optional.empty(), springArguments);
	}

	private OptionalInt runWizard(LaunchDecision decision, Consumer<String[]> boot) {
		if (decision.batch() && decision.setupFile().isEmpty()) {
			err.println("The setup wizard needs an interactive terminal, or a setup file: setup --file <path>.");
			return OptionalInt.of(SetupFailedException.FAILURE_EXIT_CODE);
		}
		SetupValues values;
		try {
			values = decision.setupFile().map(this::load).orElse(SetupValues.NONE);
		}
		catch (SetupFailedException ex) {
			printFailure(ex);
			return OptionalInt.of(ex.exitCode());
		}
		var source = new ValueSource(application.names(), values, decision.setupFile(), decision.batch(),
				new EnvironmentSnapshot(environment));
		var prompter = new ConsolePrompter(console);
		var wizard = new Wizard<>(application, prompter, source,
				entries -> boot.accept(startArguments(decision.springArguments(), entries)));
		application.quietLoggers().forEach(SetupLauncher::quiet);
		Thread cancelHook = new Thread(() -> {
			if (!wizard.hasWritten()) {
				prompter.print("");
				prompter.info(SetupCancelledException.MESSAGE);
			}
		});
		Runtime.getRuntime().addShutdownHook(cancelHook);
		try {
			return wizard.run(decision.reason());
		}
		catch (SetupFailedException ex) {
			printFailure(ex);
			return OptionalInt.of(ex.exitCode());
		}
		finally {
			try {
				Runtime.getRuntime().removeShutdownHook(cancelHook);
			}
			catch (IllegalStateException ex) {
				// The shutdown has begun (Ctrl+C): the hook runs and prints the message.
			}
		}
	}

	private SetupValues load(Path file) {
		return SetupFile.load(file, values().stream().map(SetupValue::key).toList(), application.names());
	}

	private List<SetupValue<?>> values() {
		return application.steps().stream().<SetupValue<?>>flatMap(step -> step.values().stream()).toList();
	}

	private String usage() {
		return USAGE.formatted(application.names().jar());
	}

	/**
	 * A line can quote a value of the setup file, an argument or the error of a server: its control characters must not
	 * reach the terminal.
	 */
	private void printFailure(SetupFailedException failure) {
		for (String line : failure.lines()) {
			err.println(TerminalText.printable(line));
		}
	}

	/**
	 * As arguments, the entries win over a variable of the same name that the shell still has from an earlier
	 * installation.
	 */
	private String[] startArguments(List<String> springArguments, SequencedMap<String, String> entries) {
		List<String> arguments = new ArrayList<>(springArguments);
		if (application.givesEnvEntriesAsArguments()) {
			entries.forEach((name, value) -> arguments.add("--" + name + "=" + value));
		}
		return arguments.toArray(String[]::new);
	}

	private static void quiet(String logger) {
		LoggingSystem.get(SetupLauncher.class.getClassLoader()).setLogLevel(logger, LogLevel.WARN);
	}

	private static LaunchDecision boot(String reason, List<String> springArguments) {
		return new LaunchDecision(Kind.BOOT, reason, false, Optional.empty(), springArguments);
	}

	private Optional<String> configLocationSetting(List<String> springArguments) {
		return firstSet(springArguments, EnvFileEnvironmentPostProcessor.LOCATION_PROPERTIES::contains,
				CONFIG_LOCATION_VARIABLES::contains);
	}

	private Optional<String> bootstrapSetting(List<String> springArguments) {
		ConfigurationNames names = application.configuration();
		return firstSet(springArguments, names::hasProperty, names::hasVariable);
	}

	private Optional<String> firstSet(List<String> springArguments, Predicate<String> property,
			Predicate<String> variable) {
		for (String argument : springArguments) {
			if (argument.startsWith("--")) {
				// The name as Boot reads it, up to the "=": with a space in its place, Boot does not know the property.
				String name = argument.substring(2).split("=", 2)[0];
				if (property.test(name.toLowerCase(Locale.ROOT))) {
					return Optional.of(LaunchArguments.propertyName(name));
				}
			}
		}
		for (String name : new TreeSet<>(systemProperties.stringPropertyNames())) {
			if (property.test(name.toLowerCase(Locale.ROOT))) {
				return Optional.of(LaunchArguments.propertyName(name));
			}
		}
		for (String name : new TreeSet<>(environment.keySet())) {
			if (variable.test(name)) {
				return Optional.of(name);
			}
		}
		return Optional.empty();
	}

	/**
	 * An argument or a system property would apply at this start over an answer of the setup, and a later start would
	 * not have it.
	 */
	private void rejectBootstrapProperties(List<String> springArguments) {
		for (String argument : springArguments) {
			if (argument.startsWith("--")) {
				String name = LaunchArguments.propertyName(argument.substring(2));
				if (application.configuration().hasPropertyOrSecret(name)) {
					throw environmentOnly(name, "--" + name);
				}
			}
		}
		for (String property : new TreeSet<>(systemProperties.stringPropertyNames())) {
			String name = LaunchArguments.propertyName(property);
			if (application.configuration().hasPropertyOrSecret(name)) {
				throw environmentOnly(name, "-D" + name);
			}
		}
	}

	private static SetupFailedException environmentOnly(String name, String form) {
		return SetupFailedException.usage("Use " + ConfigurationNames.variableName(name) + ", not " + form
				+ ": with setup, a bootstrap value comes from an environment variable only.");
	}

	private List<String> withSearchResult(List<String> springArguments) {
		if (configLocationSetting(springArguments).isPresent()) {
			return springArguments;
		}
		return locations.find().map(file -> withSystemLocation(file, springArguments)).orElse(springArguments);
	}

	/** Boot does not read the system directory by itself, so a file found there becomes an additional location. */
	private List<String> withSystemLocation(Path file, List<String> springArguments) {
		if (!locations.isSystemLocation(file)) {
			return springArguments;
		}
		List<String> withLocation = new ArrayList<>(springArguments);
		withLocation.add("--spring.config.additional-location=optional:file:" + file.getParent() + "/");
		return withLocation;
	}

	/** A console that is a terminal: with some console providers {@code System.console()} is non-null for a pipe. */
	private static boolean hasInteractiveTerminal() {
		Console console = System.console();
		return console != null && console.isTerminal();
	}

}
