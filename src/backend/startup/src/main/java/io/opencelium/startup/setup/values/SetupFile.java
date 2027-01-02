package io.opencelium.startup.setup.values;

import java.io.IOException;
import java.io.Reader;
import java.nio.file.AccessDeniedException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.yaml.snakeyaml.DumperOptions;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.DuplicateKeyException;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import org.yaml.snakeyaml.error.MarkedYAMLException;
import org.yaml.snakeyaml.representer.Representer;
import org.yaml.snakeyaml.resolver.Resolver;

import io.opencelium.startup.setup.exit.SetupFailedException;

public final class SetupFile {

	private SetupFile() {
	}

	public static SetupValues load(Path file, List<String> keys, SetupNames names) {
		if (Files.isDirectory(file)) {
			throw SetupFailedException.failure("The setup file " + file + " is a directory, not a file.");
		}
		Object document;
		try (Reader reader = Files.newBufferedReader(file)) {
			document = textOnlyYaml().load(reader);
		}
		catch (NoSuchFileException ex) {
			throw SetupFailedException.failure("The setup file " + file + " does not exist.");
		}
		catch (AccessDeniedException ex) {
			throw SetupFailedException.failure("The setup file " + file + " cannot be read: permission denied");
		}
		catch (IOException | RuntimeException ex) {
			throw SetupFailedException.failure("The setup file " + file + " cannot be read: " + reason(ex));
		}
		if (document == null) {
			return SetupValues.NONE;
		}
		if (!(document instanceof Map<?, ?> entries)) {
			throw SetupFailedException.failure("The setup file " + file + " must hold key: value lines.");
		}
		Map<String, String> values = new HashMap<>();
		for (Map.Entry<?, ?> entry : entries.entrySet()) {
			String key = String.valueOf(entry.getKey());
			if (!keys.contains(key)) {
				throw SetupFailedException.failure("Unknown key '" + key + "' in " + file + ". Known keys: "
						+ String.join(", ", keys) + ".", names.templateHint());
			}
			Object value = entry.getValue();
			if (value instanceof Collection || value instanceof Map) {
				throw SetupFailedException.failure("Bad value: " + key + " in " + file + ": one value is expected.");
			}
			String text = value == null ? "" : String.valueOf(value).strip();
			if (!text.isEmpty()) {
				values.put(key, text);
			}
		}
		return new SetupValues(values);
	}

	static String line(String key, String value) {
		return textOnlyYaml().dump(Map.of(key, value));
	}

	/**
	 * YAML would read {@code ~} as no value, {@code 010} as 8 and {@code yes} as true. Of a duplicate key, it would
	 * keep only the last value.
	 */
	private static Yaml textOnlyYaml() {
		var options = new LoaderOptions();
		options.setAllowDuplicateKeys(false);
		var noTypeGuessing = new Resolver() {
			@Override
			protected void addImplicitResolvers() {
				// None: a plain scalar stays a string.
			}
		};
		var dumperOptions = new DumperOptions();
		dumperOptions.setDefaultFlowStyle(DumperOptions.FlowStyle.BLOCK);
		return new Yaml(new SafeConstructor(options), new Representer(dumperOptions), dumperOptions, options,
				noTypeGuessing);
	}

	/// An error of the parser can quote a value, also a secret, so only the text of a duplicate key is shown. A tag such
	/// as `!!int` gives an error that is no `YAMLException`.
	private static String reason(Exception ex) {
		if (ex instanceof IOException || ex.getCause() instanceof IOException) {
			String message = ex.getMessage();
			return message == null ? ex.getClass().getSimpleName() : message.lines().findFirst().orElse("");
		}
		String fixed = "its YAML is not correct";
		if (!(ex instanceof MarkedYAMLException marked) || marked.getProblemMark() == null) {
			return fixed;
		}
		String problem = marked instanceof DuplicateKeyException ? marked.getProblem() : fixed;
		return problem + " (line " + (marked.getProblemMark().getLine() + 1) + ")";
	}

}
