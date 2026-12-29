package io.opencelium.execution.script.quickjs;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.stream.Collectors;

final class LocalDateModule {

	static final String PERIOD = "period";

	private static final String FILE = "local-date.js";

	private static final long MEMORY_BYTES = 32L * 1024 * 1024;

	/** {@code null} until a compile was successful. No lock is necessary, because 2 compiles give the same bytes. */
	private static volatile byte[] bytecode;

	private LocalDateModule() {
	}

	static byte[] bytecode() {
		byte[] compiled = bytecode;
		if (compiled == null) {
			compiled = QuickJsCompiler.compileOwnModule(text(), MEMORY_BYTES);
			bytecode = compiled;
		}
		return compiled;
	}

	/** Must be 1 line: {@link QuickJsErrorText} knows a call of our own code by line 1. */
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
