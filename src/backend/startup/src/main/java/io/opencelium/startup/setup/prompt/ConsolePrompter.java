package io.opencelium.startup.setup.prompt;

import java.io.PrintWriter;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.SequencedMap;
import java.util.function.Function;

import io.opencelium.common.text.TerminalText;
import io.opencelium.startup.setup.exit.SetupCancelledException;

public final class ConsolePrompter implements Prompter {

	static final String CANCEL = "q";

	static final String HELP = "?";

	private static final String HIDDEN = "(hidden)";

	private static final String MARGIN = Screen.MARGIN;

	private static final String INDENT = MARGIN + MARGIN;

	private static final String PROBLEM = "! ";

	private static final String DONE = "OK ";

	private static final String STARTS = "-> ";

	private static final String GREEN = "\u001B[32m";

	private static final String RED = "\u001B[31m";

	private static final String RESET = "\u001B[0m";

	private final ConsoleIo console;

	public ConsolePrompter(ConsoleIo console) {
		this.console = Objects.requireNonNull(console, "console");
	}

	@Override
	public int choice(String question, List<Choice> options, int defaultIndex) {
		if (options.isEmpty() || defaultIndex < 0 || defaultIndex >= options.size()) {
			throw new IllegalArgumentException("The default " + defaultIndex + " is not one of " + options.size()
					+ " options.");
		}
		print("");
		print(MARGIN + question);
		int width = options.stream().mapToInt(option -> option.label().length()).max().orElseThrow();
		for (int i = 0; i < options.size(); i++) {
			Choice option = options.get(i);
			print(INDENT + (i + 1) + ") " + option.label()
					+ " ".repeat(width - option.label().length() + 4) + option.summary());
		}
		while (true) {
			String input = ask(MARGIN + "Choice [" + (defaultIndex + 1) + "]: ");
			if (input.isEmpty()) {
				return defaultIndex;
			}
			if (input.equals(HELP)) {
				for (int i = 0; i < options.size(); i++) {
					printIndented((i + 1) + ") " + options.get(i).label() + ": " + options.get(i).help());
				}
				continue;
			}
			try {
				int number = Integer.parseInt(input);
				if (number >= 1 && number <= options.size()) {
					return number - 1;
				}
			}
			catch (NumberFormatException ex) {
				// Not a number: the same message as a number out of range.
			}
			problem("Please enter a number between 1 and " + options.size() + ".");
		}
	}

	@Override
	public String text(String question, String help, String defaultValue,
			Function<String, Optional<String>> validator) {
		while (true) {
			String input = ask(questionLine(question, "[" + defaultValue + "]"));
			if (input.equals(HELP)) {
				printIndented(help);
				continue;
			}
			String value = input.isEmpty() ? defaultValue : input;
			Optional<String> rejection = validator.apply(value);
			if (rejection.isEmpty()) {
				return value;
			}
			problem(rejection.get());
		}
	}

	@Override
	public boolean yesNo(String question, String help, boolean defaultYes) {
		while (true) {
			String input = ask(questionLine(question, defaultYes ? "[Y/n]" : "[y/N]"));
			if (input.isEmpty()) {
				return defaultYes;
			}
			if (input.equals(HELP)) {
				printIndented(help);
				continue;
			}
			switch (input.toLowerCase(Locale.ROOT)) {
				case "y", "yes" -> {
					return true;
				}
				case "n", "no" -> {
					return false;
				}
				default -> problem("Please answer y or n.");
			}
		}
	}

	@Override
	public String secret(String question) {
		PrintWriter out = console.writer();
		while (true) {
			String line = console.readLineWithoutEcho(TerminalText.printable(questionLine(question, HIDDEN)));
			if (line == null) {
				out.println();
				throw new SetupCancelledException();
			}
			if (!line.isEmpty()) {
				return line;
			}
			problem(question + " cannot be empty.");
		}
	}

	@Override
	public void answered(String question, String value, String remark) {
		print(MARGIN + Screen.padded(question) + value + "   (" + remark + ")");
	}

	@Override
	public void title(String title) {
		print(MARGIN + title);
		print(Screen.rule());
	}

	@Override
	public void step(int number, int count, String name) {
		print("");
		title("Step " + number + " of " + count + ": " + name);
	}

	@Override
	public void info(String line, String... continuation) {
		print(MARGIN + line);
		for (String more : continuation) {
			print(MARGIN + more);
		}
	}

	@Override
	public void error(String line, String... continuation) {
		problem(line);
		for (String more : continuation) {
			print(INDENT + more);
		}
	}

	@Override
	public void success(String line) {
		write(MARGIN + colored(GREEN, TerminalText.printable(DONE + line)));
	}

	@Override
	public void progress(String line) {
		print(MARGIN + STARTS + line);
	}

	@Override
	public void box(String title, SequencedMap<String, String> rows) {
		Screen.box(title, rows).forEach(this::print);
	}

	@Override
	public void list(String title, List<String> items) {
		Screen.list(title, items).forEach(this::print);
	}

	@Override
	public void print(String line) {
		write(TerminalText.printable(line));
	}

	/** Keeps the escape codes of the colors, so a text from outside must go through {@link TerminalText} before. */
	private void write(String line) {
		PrintWriter out = console.writer();
		out.println(line);
		out.flush();
	}

	private void problem(String message) {
		write(MARGIN + colored(RED, TerminalText.printable(PROBLEM + message)));
	}

	private String colored(String color, String text) {
		return console.showsColors() ? color + text + RESET : text;
	}

	private static String questionLine(String question, String brackets) {
		return MARGIN + Screen.padded(question) + brackets + ": ";
	}

	private String ask(String prompt) {
		PrintWriter out = console.writer();
		out.print(TerminalText.printable(prompt));
		out.flush();
		String line = console.readLine();
		if (line == null) {
			out.println();
			throw new SetupCancelledException();
		}
		String input = line.strip();
		if (input.equalsIgnoreCase(CANCEL)) {
			throw new SetupCancelledException();
		}
		return input;
	}

	private void printIndented(String text) {
		for (String line : text.split("\n")) {
			print(INDENT + line);
		}
	}

}
