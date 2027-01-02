package io.opencelium.startup.setup.prompt;

import java.io.Console;
import java.io.PrintWriter;
import java.util.Arrays;
import java.util.Map;

final class SystemConsoleIo implements ConsoleIo {

	private static final String NO_COLOR = "NO_COLOR";

	private static final String TERM = "TERM";

	private static final String DUMB_TERMINAL = "dumb";

	private static final String WINDOWS = "Windows";

	private static final String WINDOWS_TERMINAL_SESSION = "WT_SESSION";

	private final PrintWriter standardOut = new PrintWriter(System.out, true);

	@Override
	public String readLine() {
		return console().readLine();
	}

	@Override
	public String readLineWithoutEcho(String prompt) {
		char[] typed = console().readPassword("%s", prompt);
		if (typed == null) {
			return null;
		}
		String line = new String(typed);
		Arrays.fill(typed, '\0');
		return line;
	}

	@Override
	public PrintWriter writer() {
		Console console = System.console();
		return console != null ? console.writer() : standardOut;
	}

	@Override
	public boolean showsColors() {
		Console console = System.console();
		return showsColors(console != null && console.isTerminal(), System.getenv(),
				System.getProperty("os.name", ""));
	}

	/**
	 * On Windows, the classic console prints the escape codes as text. Windows Terminal draws them, and it sets
	 * {@code WT_SESSION}.
	 */
	static boolean showsColors(boolean terminal, Map<String, String> environment, String osName) {
		if (!terminal || hasValue(environment, NO_COLOR)) {
			return false;
		}
		if (osName.startsWith(WINDOWS)) {
			return hasValue(environment, WINDOWS_TERMINAL_SESSION);
		}
		return hasValue(environment, TERM) && !DUMB_TERMINAL.equals(environment.get(TERM));
	}

	private static boolean hasValue(Map<String, String> environment, String name) {
		String value = environment.get(name);
		return value != null && !value.isEmpty();
	}

	private static Console console() {
		Console console = System.console();
		if (console == null) {
			throw new IllegalStateException("No console is attached to this process.");
		}
		return console;
	}

}
