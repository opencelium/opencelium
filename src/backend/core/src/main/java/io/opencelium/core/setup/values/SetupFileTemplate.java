package io.opencelium.core.setup.values;

import java.util.List;

public final class SetupFileTemplate {

	static final String HEADER = """
			# OpenCelium setup file. Run: java -jar oc-app.jar setup --file <this file>
			# Every value below is the default of this machine. Remove a line, and the wizard
			# asks for it; with --batch every key is required.
			""";

	private SetupFileTemplate() {
	}

	public static String render(List<Question> questions) {
		var text = new StringBuilder(HEADER);
		for (Question question : questions) {
			text.append('\n');
			question.help().lines().forEach(line -> text.append("# ").append(line).append('\n'));
			text.append(SetupFile.line(question.key(), question.defaultValue()));
		}
		return text.toString();
	}

}
