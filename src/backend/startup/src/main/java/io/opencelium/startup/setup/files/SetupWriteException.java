package io.opencelium.startup.setup.files;

import java.io.IOException;
import java.nio.file.AccessDeniedException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class SetupWriteException extends RuntimeException {

	private final Path path;

	private final int touched;

	private final int rolledBack;

	private final Map<Path, Path> keptBackups;

	private final List<String> notUndone;

	SetupWriteException(Path path, IOException cause, int touched, int rolledBack, Map<Path, Path> keptBackups) {
		this("Cannot write " + path + ": " + describe(cause), path, cause, touched, rolledBack, keptBackups,
				List.of());
	}

	SetupWriteException(String message, Path path, Throwable cause, int touched, int rolledBack,
			Map<Path, Path> keptBackups, List<String> notUndone) {
		super(message, cause);
		this.path = path;
		this.touched = touched;
		this.rolledBack = rolledBack;
		// In the order of the plan, so the report lists the files as the summary did.
		this.keptBackups = Collections.unmodifiableMap(new LinkedHashMap<>(keptBackups));
		this.notUndone = List.copyOf(notUndone);
	}

	public Path path() {
		return path;
	}

	public String rollbackReport() {
		if (rolledBack == touched && keptBackups.isEmpty() && notUndone.isEmpty()) {
			return "Nothing was written.";
		}
		var report = new StringBuilder(rolledBack == touched ? "The files were rolled back."
				: "Rolled back " + rolledBack + " of " + touched + " files; please check " + path.getParent() + ".");
		keptBackups.forEach((target, backup) -> report.append(" The previous ").append(target).append(" is kept at ")
				.append(backup).append('.'));
		notUndone.forEach(left -> report.append(' ').append(left));
		return report.toString();
	}

	private static String describe(IOException cause) {
		return switch (cause) {
			case AccessDeniedException ex -> "permission denied";
			case FileAlreadyExistsException ex -> ex.getFile() + " is a file, not a directory";
			case NoSuchFileException ex -> ex.getFile() + " does not exist";
			default -> cause.getMessage() != null && !cause.getMessage().isBlank() ? cause.getMessage()
					: cause.getClass().getSimpleName();
		};
	}

}
