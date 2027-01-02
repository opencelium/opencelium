package io.opencelium.startup.setup.exit;

import java.util.ArrayList;
import java.util.List;

/**
 * The terminal shows the message, so it must never hold a secret. The lines stay apart, so that a line break in a
 * quoted value does not start a new line.
 */
public final class SetupFailedException extends RuntimeException {

	public static final int USAGE_EXIT_CODE = 2;

	public static final int FAILURE_EXIT_CODE = 1;

	private final List<String> lines;

	private final int exitCode;

	private SetupFailedException(List<String> lines, int exitCode) {
		super(String.join("\n", lines));
		this.lines = List.copyOf(lines);
		this.exitCode = exitCode;
	}

	public static SetupFailedException usage(String message) {
		return new SetupFailedException(List.of(message), USAGE_EXIT_CODE);
	}

	public static SetupFailedException failure(String line, String... more) {
		List<String> lines = new ArrayList<>(1 + more.length);
		lines.add(line);
		lines.addAll(List.of(more));
		return new SetupFailedException(lines, FAILURE_EXIT_CODE);
	}

	public int exitCode() {
		return exitCode;
	}

	public List<String> lines() {
		return lines;
	}

}
