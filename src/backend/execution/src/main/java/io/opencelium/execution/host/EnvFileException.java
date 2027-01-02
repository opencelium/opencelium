package io.opencelium.execution.host;

import java.nio.file.Path;
import java.util.Objects;
import java.util.Optional;

public final class EnvFileException extends RuntimeException {

	private final Path file;

	private final int line;

	private final String action;

	/** {@code problem} and {@code action} must show no value of the file, because it holds secrets. */
	public EnvFileException(Path file, int line, String problem, String action) {
		super(location(file, line) + ": " + problem);
		this.file = Objects.requireNonNull(file, "file");
		this.line = line;
		this.action = Objects.requireNonNull(action, "action");
	}

	public Path file() {
		return file;
	}

	public Optional<Integer> line() {
		return line > 0 ? Optional.of(line) : Optional.empty();
	}

	public String action() {
		return action;
	}

	private static String location(Path file, int line) {
		return line > 0 ? file + ", line " + line : file.toString();
	}

}
