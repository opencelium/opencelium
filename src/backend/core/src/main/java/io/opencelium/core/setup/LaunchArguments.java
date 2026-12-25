package io.opencelium.core.setup;

import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import io.opencelium.core.setup.exit.SetupFailedException;

/**
 * The command line of {@code java -jar oc-app.jar}, split into what the setup understands and what goes to Spring
 * Boot. The setup's own parts are one optional {@link Subcommand}, {@code --file <path>} (also
 * {@code --file=<path>} and {@code -f <path>}), {@code --template}, {@code --batch}, and {@code --help}
 * ({@code -h}, {@code help}). Everything
 * else is passed on unchanged and in its original order, so {@code --server.port=9091} works as it does with Boot
 * alone. Parsed by hand: a handful of flags does not justify a command line library.
 *
 * @param subcommand      the bare word that selects what runs, when one is given
 * @param setupFile     the path behind {@code --file}, as typed, when the flag is given
 * @param batch           {@code --batch}: never ask a question
 * @param template        {@code --template}: print the template of the setup file and do nothing else
 * @param help            {@code --help}, {@code -h} or {@code help}: print the usage and do nothing else
 * @param springArguments the arguments for Spring Boot, without the setup's own
 */
public record LaunchArguments(Optional<Subcommand> subcommand, Optional<Path> setupFile, boolean batch,
		boolean template, boolean help, List<String> springArguments) {

	static final String FILE_FLAG = "--file";

	static final String SHORT_FILE_FLAG = "-f";

	static final String TEMPLATE_FLAG = "--template";

	/** Never ask: fail where an answer would be needed, as ssh and gpg mean by batch. */
	static final String BATCH_FLAG = "--batch";

	private static final List<String> HELP_WORDS = List.of("--help", "-h", "help");

	/** A word that can be a mistyped command, and not a secret: only small letters and hyphens. */
	private static final Pattern LOOKS_LIKE_COMMAND = Pattern.compile("[a-z][a-z-]*");

	private static final Pattern PROPERTY_NAME = Pattern.compile("[A-Za-z][A-Za-z0-9.\\[\\]_-]*");

	public LaunchArguments {
		Objects.requireNonNull(subcommand, "subcommand");
		Objects.requireNonNull(setupFile, "setupFile");
		springArguments = List.copyOf(springArguments);
	}

	/**
	 * @throws SetupFailedException with exit code 2 when a bare word is not a known command, or {@code --file}
	 *                              has no file path
	 */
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
				// The path is the next argument, unless there is none or it is a flag itself.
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
	 * The message for a word that is no command. The word can be a value after a space instead of {@code =}, or the
	 * rest of a value with a space, and thus a password. So it shows only when no option is before it and it looks
	 * like a mistyped command.
	 *
	 * @param before          the argument before the word; empty when the word is the first one
	 * @param springArguments the options before the word that go to Spring Boot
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

	/**
	 * The name of a property at the start of {@code text}, without the value behind it, also when a space stands in
	 * place of the {@code =}; empty when {@code text} does not start with a name.
	 */
	static String propertyName(String text) {
		Matcher name = PROPERTY_NAME.matcher(text);
		return name.lookingAt() ? name.group() : "";
	}

	/** Whether the setup wizard was asked for with the {@code setup} command. */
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
