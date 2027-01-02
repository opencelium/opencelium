package io.opencelium.startup.setup.prompt;

import java.util.List;
import java.util.Optional;
import java.util.SequencedMap;
import java.util.function.Function;

/**
 * Each control character in a text must show as {@code ?}, because a text can come from a server or from a file. Only a
 * help text keeps its line breaks.
 */
public interface Prompter {

	int choice(String question, List<Choice> options, int defaultIndex);

	String text(String question, String help, String defaultValue, Function<String, Optional<String>> validator);

	boolean yesNo(String question, String help, boolean defaultYes);

	/**
	 * Each text that is not empty is the answer as typed, also {@code q} and {@code ?}: a password can have this text.
	 */
	String secret(String question);

	void answered(String question, String value, String remark);

	void title(String title);

	void step(int number, int count, String name);

	void info(String line, String... continuation);

	void error(String line, String... continuation);

	void success(String line);

	void progress(String line);

	void box(String title, SequencedMap<String, String> rows);

	void list(String title, List<String> items);

	void print(String line);

}
