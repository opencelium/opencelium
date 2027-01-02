package io.opencelium.startup.setup.values;

import java.util.List;

public final class SetupFileTemplate {

	private SetupFileTemplate() {
	}

	public static String render(SetupNames names, List<SetupValue<?>> values) {
		var text = new StringBuilder(header(names));
		for (SetupValue<?> value : values) {
			text.append('\n');
			value.help().lines().forEach(line -> text.append("# ").append(line).append('\n'));
			text.append(SetupFile.line(value.key(), value.defaultValue()));
		}
		return text.toString();
	}

	private static String header(SetupNames names) {
		return """
				# %s setup file. Run: %s --file <this file>
				# Every value below is the default of this machine. Remove a line, and the wizard
				# asks for it; with --batch every key is required.
				""".formatted(names.product(), names.setupCommand());
	}

}
