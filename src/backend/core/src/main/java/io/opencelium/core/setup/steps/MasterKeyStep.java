package io.opencelium.core.setup.steps;

import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Function;

import io.opencelium.common.text.TerminalText;
import io.opencelium.core.secrets.keys.RootKeyGenerator;
import io.opencelium.core.secrets.keys.RootKeyResolver;
import io.opencelium.startup.setup.exit.SetupFailedException;
import io.opencelium.startup.setup.files.PlannedAction;
import io.opencelium.startup.setup.files.SetupActionException;
import io.opencelium.startup.setup.prompt.Choice;
import io.opencelium.startup.setup.prompt.Prompter;
import io.opencelium.startup.setup.steps.SetupStep;
import io.opencelium.startup.setup.values.EnvironmentSnapshot;
import io.opencelium.startup.setup.values.SetupValue;
import io.opencelium.startup.setup.values.ValueSource;

public final class MasterKeyStep implements SetupStep<SetupContext> {

	static final String QUESTION = "How do you give OpenCelium its master key?";

	static final String BACKUP_QUESTION = "I have backed up the master key";

	private static final String KEY = "master-key";

	private static final String GENERATE = "generate";

	private static final String ENV = "env";

	private static final String FILE_PREFIX = "file:";

	private static final String HOME = "~";

	private static final String VARIABLE = RootKeyResolver.ENV_VARIABLE;

	private static final List<String> PURPOSE = List.of(
			"OpenCelium encrypts the credentials that it keeps, for example the API passwords and tokens",
			"of your connectors. The master key is the root key of this encryption.",
			"The master key stays outside the database: a copy of the database without it shows no credential.",
			"Keep a backup of the master key, but not in the same place as the database backup.",
			"Without the master key, OpenCelium cannot decrypt the credentials, and a new master key does not help.");

	private static final String WORDS = """
			How OpenCelium gets its master key:
			  generate      a new master key in <data-dir>/master.key; a master key that is there stays
			  env           the environment variable OC_MASTER_KEY
			  file:<path>   a key file that you have""";

	private static final String KEY_FILE_HELP = "Choose this when the master key is in a file, for example a mounted"
			+ " secret. OpenCelium reads the file at this path at each start, so keep it there. With the service, the"
			+ " system user opencelium must be able to read the file, as its owner or through its group, never as any"
			+ " other account. Do not put it under /tmp: the service does not see /tmp, and a reboot can delete it."
			+ " Make a key file that only you can read with: (umask 077; openssl rand -base64 32 > master.key)";

	private static final String VARIABLE_HELP = "To give the master key in " + RootKeyResolver.ENV_VARIABLE
			+ " instead, for example from a secret store: end the setup with q, set the variable, for example with"
			+ " export " + RootKeyResolver.ENV_VARIABLE + "=\"$(openssl rand -base64 32)\", and run the setup again."
			+ " The setup then takes the variable and shows no menu. Set it in the environment of the service too.";

	private static final String NO_GENERATE_WITH_DATA_KEYS = "the database holds encrypted data keys, so the setup"
			+ " generates no master key; use " + ENV + " or " + FILE_PREFIX + "<path>.";

	private enum Source { GENERATE, KEEP, KEY_FILE }

	private final MasterKeyGuard guard;

	private final Consumer<String> standardError;

	private final Path home;

	public MasterKeyStep() {
		this(new MasterKeyGuard(), System.err::println, Path.of(System.getProperty("user.home")));
	}

	public MasterKeyStep(MasterKeyGuard guard, Consumer<String> standardError, Path home) {
		this.guard = Objects.requireNonNull(guard, "guard");
		this.standardError = Objects.requireNonNull(standardError, "standardError");
		this.home = Objects.requireNonNull(home, "home").toAbsolutePath().normalize();
	}

	@Override
	public String name() {
		return "Master key";
	}

	@Override
	public List<SetupValue<?>> values() {
		// The template needs no check, and the check of a run needs the answers of the earlier steps.
		return List.of(masterKey(word -> Optional.empty()));
	}

	@Override
	public List<String> variables(EnvironmentSnapshot environment) {
		List<String> variables = new ArrayList<>();
		environment.value(SetupContext.MASTER_KEY_FILE).ifPresent(file -> variables.add(file.variable()));
		environment.text(VARIABLE).ifPresent(key -> variables.add(VARIABLE));
		return variables;
	}

	private static SetupValue<String> masterKey(Function<String, Optional<String>> check) {
		return SetupValue.of(KEY, "Master key", String.join("\n", PURPOSE) + "\n" + WORDS, GENERATE, check,
				Function.identity());
	}

	@Override
	public void run(SetupContext context, Prompter prompter) {
		Path dataDir = context.dataDir()
				.orElseThrow(() -> new IllegalStateException("The data directory step did not run."));
		ValueSource values = context.values();
		EnvironmentSnapshot environment = values.environment();
		Optional<String> keyVariable = environment.text(VARIABLE);
		Optional<EnvironmentSnapshot.Value> fileVariable = environment.value(SetupContext.MASTER_KEY_FILE);
		checkVariables(keyVariable, fileVariable, environment);
		boolean dataKeys = guard.run(context.mongoConnection(), dataDir, environment);
		Path dataDirKey = dataDir.resolve(RootKeyResolver.DATA_DIR_FILE_NAME);
		boolean keep = Files.exists(dataDirKey);
		if (keep) {
			RootKeyResolver.fileProblem(dataDirKey).ifPresent(problem -> {
				throw SetupFailedException.failure(problem + " Restore it from your backup, or delete it when no"
						+ " credential is stored yet.");
			});
		}
		fileVariable.ifPresent(variable -> agreeWithKeyFileVariable(values, variable));
		boolean fromVariable = keyVariable.isPresent() || fileVariable.isPresent();
		// A variable answers the question, so a setup file without the key is no missing value in batch mode.
		Optional<String> word = fromVariable && values.fromFile(KEY).isEmpty() ? Optional.empty()
				: values.given(masterKey(value -> wordProblem(value, dataKeys, keep, keyVariable, context)), prompter);
		if (word.isPresent()) {
			fromWord(word.get(), keep, dataDirKey, fileVariable, context, prompter);
			return;
		}
		prompter.info(PURPOSE.getFirst(), PURPOSE.subList(1, PURPOSE.size()).toArray(String[]::new));
		if (keyVariable.isPresent()) {
			prompter.print("");
			prompter.info(VARIABLE + " is set in the environment of this setup, so the setup shows no menu.");
			variable(context, prompter);
			return;
		}
		if (fileVariable.isPresent()) {
			prompter.print("");
			keyFileVariable(fileVariable.get(), context, prompter);
			return;
		}
		fromMenu(menu(dataKeys, keep), dataDirKey, context, prompter);
	}

	private static void checkVariables(Optional<String> keyVariable, Optional<EnvironmentSnapshot.Value> fileVariable,
			EnvironmentSnapshot environment) {
		if (keyVariable.isPresent() && fileVariable.isPresent()) {
			String both = VARIABLE + " and " + fileVariable.get().variable();
			throw SetupFailedException.failure("Bad value: " + both + " are both set in the environment, and the start"
					+ " does not accept both.", "Remove 1 of them: the master key must come from exactly 1 source. Each"
							+ " start reads them, so the setup does not ask.");
		}
		keyVariable.flatMap(key -> RootKeyResolver.textProblem(key, VARIABLE)).ifPresent(problem -> {
			throw ValueSource.badVariable(List.of(VARIABLE), problem);
		});
		fileVariable.ifPresent(variable -> {
			String asWritten = environment.text(variable.variable()).orElse(variable.text());
			if (RootKeyResolver.textProblem(asWritten, variable.variable()).isEmpty()) {
				throw ValueSource.badVariable(List.of(variable.variable()), "This is a master key, not the path of a"
						+ " key file. Give the master key in " + VARIABLE + " instead.");
			}
			Optional<String> problem;
			try {
				problem = RootKeyResolver.fileProblem(Path.of(variable.text()));
			}
			catch (InvalidPathException ex) {
				problem = Optional.of("This is not a valid path: " + ex.getReason() + ".");
			}
			problem.ifPresent(text -> {
				throw ValueSource.badVariable(List.of(variable.variable()), text);
			});
		});
	}

	private void agreeWithKeyFileVariable(ValueSource values, EnvironmentSnapshot.Value variable) {
		Optional<String> word = values.fromFile(KEY)
				.filter(text -> text.equals(GENERATE) || text.equals(ENV) || text.startsWith(FILE_PREFIX));
		if (word.isPresent() && !sameKeyFile(word.get(), variable)) {
			throw values.different(KEY, List.of(variable.variable()));
		}
	}

	private boolean sameKeyFile(String word, EnvironmentSnapshot.Value variable) {
		if (!word.startsWith(FILE_PREFIX)) {
			return false;
		}
		try {
			return keyFilePath(word.substring(FILE_PREFIX.length())).equals(Path.of(variable.text()));
		}
		catch (InvalidPathException ex) {
			// Not a path: the check of the word names the problem.
			return true;
		}
	}

	/**
	 * The guard stops the setup before the menu when the master key of the stored data keys is missing. The check for
	 * data keys stays here, so that a change of that order cannot offer a new key.
	 */
	private static List<Source> menu(boolean dataKeys, boolean keep) {
		List<Source> sources = new ArrayList<>();
		if (keep) {
			sources.add(Source.KEEP);
		}
		else if (!dataKeys) {
			sources.add(Source.GENERATE);
		}
		sources.add(Source.KEY_FILE);
		return sources;
	}

	private void fromMenu(List<Source> sources, Path dataDirKey, SetupContext context, Prompter prompter) {
		List<Choice> choices = sources.stream().map(source -> choice(source, dataDirKey)).toList();
		while (true) {
			switch (sources.get(prompter.choice(QUESTION, choices, 0))) {
				case GENERATE -> {
					generate(dataDirKey, context, prompter);
					return;
				}
				case KEEP -> {
					keep(dataDirKey, context);
					return;
				}
				case KEY_FILE -> {
					String path = prompter.text("Key file", KEY_FILE_HELP, "",
							answer -> keyFileProblem(answer, context));
					context.setMasterKeyFile(keyFilePath(path));
					return;
				}
			}
		}
	}

	private void fromWord(String word, boolean keep, Path dataDirKey, Optional<EnvironmentSnapshot.Value> fileVariable,
			SetupContext context, Prompter prompter) {
		if (word.equals(GENERATE)) {
			if (keep) {
				keep(dataDirKey, context);
			}
			else {
				generate(dataDirKey, context, prompter);
			}
		}
		else if (word.equals(ENV)) {
			variable(context, prompter);
		}
		else if (fileVariable.isPresent()) {
			keyFileVariable(fileVariable.get(), context, prompter);
		}
		else {
			context.setMasterKeyFile(keyFilePath(word.substring(FILE_PREFIX.length())));
		}
	}

	/**
	 * A message can quote the path of a key file, but no other word: it can be a master key. The refusal of
	 * {@code generate} cannot occur while the guard runs first. It stays for the same reason as the check in
	 * {@link #menu}.
	 */
	private Optional<String> wordProblem(String word, boolean dataKeys, boolean keep, Optional<String> keyVariable,
			SetupContext context) {
		if (keyVariable.isPresent() && !word.equals(ENV)) {
			return Optional.of(VARIABLE + " is set in the environment of this setup, and the start takes the master key"
					+ " from it; use " + ENV + ", or unset the variable.");
		}
		if (word.equals(GENERATE)) {
			return dataKeys && !keep ? Optional.of(NO_GENERATE_WITH_DATA_KEYS) : Optional.empty();
		}
		if (word.equals(ENV)) {
			return keyVariable.isEmpty() ? Optional.of(VARIABLE + " is not set in the environment of this setup.")
					: Optional.empty();
		}
		if (word.startsWith(FILE_PREFIX)) {
			return keyFileProblem(word.substring(FILE_PREFIX.length()), context);
		}
		return Optional.of("The value is not one of: " + GENERATE + ", " + ENV + ", " + FILE_PREFIX + "<path>.");
	}

	private Optional<String> keyFileProblem(String value, SetupContext context) {
		if (value.isEmpty()) {
			return Optional.of("Please type the path of the key file.");
		}
		if (RootKeyResolver.textProblem(value, "The answer").isEmpty()) {
			return Optional.of("This is a master key, not the path of a key file. Type the path of the file.");
		}
		try {
			Path file = keyFilePath(value);
			return RootKeyResolver.fileProblem(file)
					.or(() -> guard.keyFileProblem(context.mongoConnection(), file));
		}
		catch (InvalidPathException ex) {
			return Optional.of("This is not a valid path: " + ex.getReason() + ".");
		}
	}

	/** Absolute, because the service can start in another working directory. */
	private Path keyFilePath(String value) {
		String expanded = value.equals(HOME) ? home.toString()
				: value.startsWith(HOME + "/") ? home.resolve(value.substring(2)).toString() : value;
		return Path.of(expanded).toAbsolutePath().normalize();
	}

	private void generate(Path dataDirKey, SetupContext context, Prompter prompter) {
		context.filePlan().add(new NewMasterKey(dataDirKey, context.values().batch(), prompter, standardError));
		context.setMasterKeyInDataDir("a new master key in " + dataDirKey);
	}

	private static void keep(Path dataDirKey, SetupContext context) {
		context.setMasterKeyInDataDir("the master key in " + dataDirKey + " (kept)");
	}

	private static void variable(SetupContext context, Prompter prompter) {
		prompter.info("OpenCelium takes the master key from " + VARIABLE + ", and the setup writes it nowhere.",
				"Set " + VARIABLE + " in the environment of the service too, with the same value.");
		context.setMasterKeyFromVariable("the variable " + VARIABLE, VARIABLE);
	}

	private static void keyFileVariable(EnvironmentSnapshot.Value variable, SetupContext context, Prompter prompter) {
		prompter.answered("Key file", variable.text(), "from the environment: " + variable.variable());
		prompter.info("OpenCelium reads the master key from this file, and the setup writes the path nowhere.",
				"Set " + variable.variable() + " in the environment of the service too, with the same path.");
		context.setMasterKeyFromVariable("the key file " + variable.text() + " from " + variable.variable(),
				variable.variable());
	}

	private static Choice choice(Source source, Path dataDirKey) {
		return switch (source) {
			case GENERATE -> new Choice("Generate", "a new master key in " + dataDirKey, "Choose this when you install"
					+ " OpenCelium on 1 host and have no master key. The setup writes 32 random bytes to " + dataDirKey
					+ ", readable by its owner only, and asks you to back up the file after the write.");
			case KEEP -> new Choice("Keep", "the master key in " + dataDirKey, dataDirKey + " holds the master key of"
					+ " this installation. The setup keeps it and writes no new one: a new master key could not decrypt"
					+ " what this one encrypted.");
			case KEY_FILE -> new Choice("Key file", "a master key that you have, in a file", KEY_FILE_HELP + "\n"
					+ VARIABLE_HELP);
		};
	}

	private static final class NewMasterKey implements PlannedAction {

		private final Path path;

		private final boolean batch;

		private final Prompter prompter;

		private final Consumer<String> standardError;

		private final List<Path> madeDirectories = new ArrayList<>();

		private boolean made;

		NewMasterKey(Path path, boolean batch, Prompter prompter, Consumer<String> standardError) {
			this.path = path;
			this.batch = batch;
			this.prompter = prompter;
			this.standardError = standardError;
		}

		@Override
		public String description() {
			return "Write a new master key to " + path + " and ask you to back it up";
		}

		@Override
		public void run() {
			make();
			if (batch) {
				for (String line : List.of("Back up the master key now: " + path, PURPOSE.get(3), PURPOSE.get(4))) {
					standardError.accept(TerminalText.printable(line));
				}
				return;
			}
			var rows = new LinkedHashMap<String, String>();
			rows.put("Backup", "keep a copy, but not in the same place as the database backup");
			rows.put("If it is lost", "OpenCelium cannot decrypt the credentials, and a new key does not help");
			prompter.print("");
			prompter.info("The master key is in " + path);
			prompter.box("Back up the master key", rows);
			String help = "y: a copy of " + path + " is in a safe place.\nn: the setup shows the path again.";
			while (!prompter.yesNo(BACKUP_QUESTION, help, false)) {
				prompter.info("The master key is in " + path + ". Copy it to a safe place, then answer y.");
			}
		}

		private void make() {
			try {
				for (Path dir = path.getParent(); dir != null && !Files.exists(dir); dir = dir.getParent()) {
					madeDirectories.addFirst(dir);
				}
				Files.createDirectories(path.getParent());
				new RootKeyGenerator().write(path);
				made = true;
			}
			catch (FileAlreadyExistsException ex) {
				throw new SetupActionException("A master key appeared at " + path + " after the summary. The setup"
						+ " keeps it and writes no new one; run the setup again to keep it.");
			}
			catch (IOException ex) {
				throw new SetupActionException("Cannot write the master key to " + path + ": " + ex.getMessage() + ".");
			}
		}

		@Override
		public Optional<String> undo() {
			// Never a delete: a service can start with the new key during the backup question, and the setup cannot see
			// this for certain. The service stores its first data key later, or in another database.
			if (made) {
				return Optional.of("The new master key stays at " + path + ", because OpenCelium can already use it. Do"
						+ " not delete it, and keep a backup of it: without this key, OpenCelium cannot decrypt the"
						+ " credentials that it stored. Run the setup again with the same database and the data"
						+ " directory " + path.getParent() + ": the setup keeps this key.");
			}
			for (Path dir : madeDirectories.reversed()) {
				try {
					Files.deleteIfExists(dir);
				}
				catch (IOException ex) {
					// A directory that is not empty any more stays.
				}
			}
			return Optional.empty();
		}

	}

}
