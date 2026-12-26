package io.opencelium.execution.script.quickjs;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.stream.Collectors;

/**
 * The JavaScript module that gives {@code Date} the local time zone of the workflow. It runs in the sandbox before the
 * module of the script, and it replaces the functions of {@code Date} there. The code of the script calls these functions,
 * but it cannot get the question to the process that they use.
 * <p>
 * It is the same for all scripts and time zones, so QuickJS compiles it 1 time for the process. In the module of each
 * script, it would make each compile slower, and it would use a part of the memory of the script.
 */
final class LocalDateModule {

	/** The host function that gives the offset around a time, as {@link OffsetPeriod#at} writes it. */
	static final String PERIOD = "period";

	private static final String FILE = "local-date.js";

	/** Far more than the compile of this module needs. */
	private static final long MEMORY_BYTES = 32L * 1024 * 1024;

	/** {@code null} until a compile was successful. No code changes the bytes. */
	private static volatile byte[] bytecode;

	private LocalDateModule() {
	}

	/**
	 * Compiles the module when this process has no bytecode of it. An interrupt of the thread stops the compile, so the
	 * next call starts it again. 2 threads can compile it at the same time, and they get the same bytes.
	 */
	static byte[] bytecode() {
		byte[] compiled = bytecode;
		if (compiled == null) {
			compiled = QuickJsCompiler.compileOwnModule(text(), MEMORY_BYTES);
			bytecode = compiled;
		}
		return compiled;
	}

	/**
	 * The text is 1 line, because {@link QuickJsErrorText} looks for the line of an error in the code of the script. It
	 * knows a call of our own code by the first line.
	 */
	private static String text() {
		try (InputStream file = LocalDateModule.class.getResourceAsStream(FILE)) {
			return new String(file.readAllBytes(), StandardCharsets.UTF_8).lines()
				.map(String::strip)
				.filter(line -> !line.startsWith("//"))
				.collect(Collectors.joining(" "))
				.replace("HOST", ScriptModule.HOST)
				.replace("PERIOD", PERIOD);
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}

}
