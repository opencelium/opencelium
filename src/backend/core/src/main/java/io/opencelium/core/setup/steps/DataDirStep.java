package io.opencelium.core.setup.steps;

import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;

import io.opencelium.common.text.TerminalText;
import io.opencelium.core.config.OpenCeliumProperties;
import io.opencelium.startup.DataDirDefaults;
import io.opencelium.startup.setup.prompt.Prompter;
import io.opencelium.startup.setup.steps.SetupStep;
import io.opencelium.startup.setup.values.SetupProperty;
import io.opencelium.startup.setup.values.SetupValue;

public final class DataDirStep implements SetupStep<SetupContext> {

	private static final String HELP = """
			Where OpenCelium keeps its local state, for example the master key.
			On Linux the usual place is /var/lib/opencelium. The directory must be writable by the user that runs
			OpenCelium; it is made at the first start.""";

	private static final String HOME = "~";

	private final Path defaultDir;

	private final Path home;

	public DataDirStep() {
		this(DataDirDefaults.forThisHost().resolve(), Path.of(System.getProperty("user.home")));
	}

	DataDirStep(Path defaultDir, Path home) {
		this.defaultDir = Objects.requireNonNull(defaultDir, "defaultDir");
		this.home = Objects.requireNonNull(home, "home").toAbsolutePath().normalize();
	}

	@Override
	public String name() {
		return "Data directory";
	}

	@Override
	public List<SetupValue<?>> values() {
		return List.of(dataDir());
	}

	private SetupValue<Path> dataDir() {
		return SetupValue.of("data-dir", "Data directory", HELP, abbreviated(defaultDir), this::check,
				text -> absolute(expanded(text))).property(SetupProperty.path(OpenCeliumProperties.DATA_DIR));
	}

	@Override
	public void run(SetupContext context, Prompter prompter) {
		context.setDataDir(context.ask(dataDir(), prompter));
	}

	Optional<String> check(String value) {
		// Refused, because a help text keeps the line break of a path. The message names the code and not the path: the
		// terminal shows each control character as "?".
		OptionalInt control = TerminalText.firstControl(value);
		if (control.isPresent()) {
			return Optional.of("The data directory has the control character U+%04X.".formatted(control.getAsInt()));
		}
		Path dir;
		try {
			dir = absolute(expanded(value));
		}
		catch (InvalidPathException ex) {
			return Optional.of("'" + value + "' is not a valid path: " + ex.getReason() + ".");
		}
		if (Files.exists(dir)) {
			if (!Files.isDirectory(dir)) {
				return Optional.of(dir + " is a file, not a directory.");
			}
			return Files.isWritable(dir) ? Optional.empty() : Optional.of(dir + " is not writable by this user.");
		}
		Path ancestor = dir.getParent();
		while (ancestor != null && !Files.exists(ancestor)) {
			ancestor = ancestor.getParent();
		}
		if (ancestor == null) {
			return Optional.of(dir + " cannot be created.");
		}
		if (!Files.isDirectory(ancestor)) {
			return Optional.of(dir + " cannot be created: " + ancestor + " is a file.");
		}
		if (!Files.isWritable(ancestor)) {
			return Optional.of(dir + " cannot be created: " + ancestor + " is not writable by this user.");
		}
		return Optional.empty();
	}

	private String abbreviated(Path dir) {
		if (dir.equals(home)) {
			return HOME;
		}
		return dir.startsWith(home) ? HOME + "/" + home.relativize(dir) : dir.toString();
	}

	private String expanded(String value) {
		if (value.equals(HOME)) {
			return home.toString();
		}
		return value.startsWith(HOME + "/") ? home.resolve(value.substring(2)).toString() : value;
	}

	private static Path absolute(String value) {
		return Path.of(value).toAbsolutePath().normalize();
	}

}
