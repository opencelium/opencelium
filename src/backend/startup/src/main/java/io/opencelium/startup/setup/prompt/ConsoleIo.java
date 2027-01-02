package io.opencelium.startup.setup.prompt;

import java.io.PrintWriter;

public interface ConsoleIo {

	/** {@code null} when the input has ended. */
	String readLine();

	/**
	 * The console must print the prompt itself, after it switches the echo off: a prompt before that shows the first
	 * characters of a pasted answer. {@code null} when the input has ended.
	 */
	String readLineWithoutEcho(String prompt);

	PrintWriter writer();

	boolean showsColors();

	static ConsoleIo ofSystemConsole() {
		return new SystemConsoleIo();
	}

}
