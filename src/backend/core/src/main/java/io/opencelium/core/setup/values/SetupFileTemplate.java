package io.opencelium.core.setup.values;

import java.util.List;

/**
 * The template of the setup file, printed by {@code setup --template}: a header that says how to use the file,
 * then one block for each of the given questions, with the help text as comment lines and
 * {@code key: default}. The defaults are those of the machine that prints the template, so the file is ready to
 * use as it is, and it loads back to exactly the values it shows.
 */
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
