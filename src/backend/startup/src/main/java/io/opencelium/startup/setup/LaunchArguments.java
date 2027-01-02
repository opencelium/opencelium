package io.opencelium.startup.setup;

import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import io.opencelium.startup.setup.exit.SetupFailedException;

public record LaunchArguments(Optional<Subcommand> subcommand, Optional<Path> setupFile, boolean batch,
		boolean template, boolean help, List<String> springArguments) {

	static final String FILE_FLAG = "--file";

	static final String SHORT_FILE_FLAG = "-f";

	static final String TEMPLATE_FLAG = "--template";

	static final String BATCH_FLAG = "--batch";

	private static final List<String> HELP_WORDS = List.of("--help", "-h", "help");

	private static final Pattern LOOKS_LIKE_COMMAND = Pattern.compile("[a-z][a-z-]*");

	private static final Pattern PROPERTY_NAME = Pattern.compile("[A-Za-z][A-Za-z0-9.\\[\\]_-]*");

	public LaunchArguments {
		Objects.requireNonNull(subcommand, "subcommand");
		Objects.requireNonNull(setupFile, "setupFile");
		springArguments = List.copyOf(springArguments);
	}

	public static LaunchArguments parse(String... args) {
		Subcommand subcommand = null;
		Path setupFile = null;
		boolean batch = false;
		boolean template = false;
		boolean help = false;
		List<String> springArguments = new ArrayList<>();
		for (int i = 0; i < args.length; i++) {
			String arg = args[i];
			if (HELP_WORDS.contains(arg)) {
				help = true;
			}
			else if (arg.equals(BATCH_FLAG)) {
				batch = true;
			}
			else if (arg.equals(TEMPLATE_FLAG)) {
				template = true;
			}
			else if (arg.equals(FILE_FLAG) || arg.equals(SHORT_FILE_FLAG)) {
				if (i + 1 >= args.length || args[i + 1].startsWith("-")) {
					throw SetupFailedException.usage(FILE_FLAG + " needs the path of the setup file.");
				}
				setupFile = filePath(args[++i]);
			}
			else if (arg.startsWith(FILE_FLAG + "=")) {
				setupFile = filePath(arg.substring(FILE_FLAG.length() + 1));
			}
			else if (arg.startsWith("-")) {
				springArguments.add(arg);
			}
			else {
				String before = i > 0 ? args[i - 1] : "";
				subcommand = Subcommand.parse(arg).orElseThrow(
						() -> SetupFailedException.usage(unknownCommand(arg, before, springArguments)));
			}
		}
		return new LaunchArguments(Optional.ofNullable(subcommand), Optional.ofNullable(setupFile), batch,
				template, help, springArguments);
	}

	/**
	 * The word can be a part of a password: a value after a space in place of {@code =}, or the rest of a value with a
	 * space. So the message shows it only when no option is before it and it looks like a mistyped command.
	 */
	private static String unknownCommand(String word, String before, List<String> springArguments) {
		String option = before.startsWith("--") && springArguments.contains(before) ? propertyName(before.substring(2))
				: "";
		if (!option.isEmpty()) {
			return "Unknown command after --" + option + ". Write an option as --" + option
					+ "=<value>, with quotes when the value has a space.";
		}
		return springArguments.isEmpty() && LOOKS_LIKE_COMMAND.matcher(word).matches()
				? "Unknown command '" + word + "'."
				: "Unknown command. The word is not shown, because it can be a secret.";
	}

	/** Stops at a space too, not only at {@code =}: the rest can be a password, and a message shows the result. */
	static String propertyName(String text) {
		Matcher name = PROPERTY_NAME.matcher(text);
		return name.lookingAt() ? name.group() : "";
	}

	/** Without the arguments of Spring Boot: one of them can be a password. */
	@Override
	public String toString() {
		return "LaunchArguments[subcommand=" + subcommand + ", setupFile=" + setupFile + ", batch=" + batch
				+ ", template=" + template + ", help=" + help + ", springArguments=" + springArguments.size() + "]";
	}

	public boolean isSetup() {
		return subcommand.filter(Subcommand.SETUP::equals).isPresent();
	}

	private static Path filePath(String value) {
		if (value.isBlank()) {
			throw SetupFailedException.usage(FILE_FLAG + " needs the path of the setup file.");
		}
		try {
			return Path.of(value);
		}
		catch (InvalidPathException ex) {
			throw SetupFailedException.usage("'" + value + "' is not a valid path for " + FILE_FLAG + ".");
		}
	}

}
