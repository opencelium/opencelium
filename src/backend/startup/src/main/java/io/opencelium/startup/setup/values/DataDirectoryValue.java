package io.opencelium.startup.setup.values;

import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.Optional;
import java.util.OptionalInt;

import io.opencelium.common.text.TerminalText;
import io.opencelium.startup.DataDirectory;

/// The check makes no directory, because the setup makes nothing before the summary.
public final class DataDirectoryValue {

	private static final String HOME = "~";

	private DataDirectoryValue() {
	}

	public static SetupValue<Path> of(String help, Path defaultDir, Path home) {
		Path userHome = home.toAbsolutePath().normalize();
		return SetupValue.of("data-dir", "Data directory", help, abbreviated(defaultDir, userHome),
				text -> problem(text, userHome), text -> absolute(expanded(text, userHome)))
				.property(SetupProperty.path(DataDirectory.PROPERTY));
	}

	private static Optional<String> problem(String value, Path home) {
		// Refused, because a help text keeps the line break of a path. The message names the code and not the path: the
		// terminal shows each control character as "?".
		OptionalInt control = TerminalText.firstControl(value);
		if (control.isPresent()) {
			return Optional.of("The data directory has the control character U+%04X.".formatted(control.getAsInt()));
		}
		Path dir;
		try {
			dir = absolute(expanded(value, home));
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

	private static String abbreviated(Path dir, Path home) {
		if (dir.equals(home)) {
			return HOME;
		}
		return dir.startsWith(home) ? HOME + "/" + home.relativize(dir) : dir.toString();
	}

	private static String expanded(String value, Path home) {
		if (value.equals(HOME)) {
			return home.toString();
		}
		return value.startsWith(HOME + "/") ? home.resolve(value.substring(2)).toString() : value;
	}

	private static Path absolute(String value) {
		return Path.of(value).toAbsolutePath().normalize();
	}

}
