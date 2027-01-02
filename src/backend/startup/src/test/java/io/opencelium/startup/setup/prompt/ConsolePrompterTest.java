package io.opencelium.startup.setup.prompt;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;

import org.junit.jupiter.api.Test;

import io.opencelium.startup.setup.exit.SetupCancelledException;
import io.opencelium.startup.testsupport.fake.ScriptedConsoleIo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

/**
 * The prompts on a console: Enter takes the default, anything the prompt cannot accept is explained and asked
 * again, {@code ?} prints the help text, and {@code q} or the end of the input cancels the setup. Bad input never
 * ends the wizard. The layout, in plain characters: a question is its label padded to one column, the default in
 * brackets, and a colon; a problem starts with {@code !}; help is indented under the question. The question for a
 * secret is read without an echo, and each text that is not empty is its answer, also {@code q} and {@code ?}.
 */
class ConsolePrompterTest {

	private static final List<Choice> MODES = List.of(
			new Choice("Self-host", "one company, one database", "Help for self-host."),
			new Choice("Cloud", "many tenants", "Help for cloud."));

	private static final String QUESTION = "How will this OpenCelium run?";

	private static final String PROMPT = "  Choice [1]: ";

	private static final String RANGE_MESSAGE = "  ! Please enter a number between 1 and 2.";

	private static final String DIR_QUESTION = "Data directory";

	private static final String DIR_PROMPT = "  Data directory  [/srv/oc]: ";

	/** A short label is padded to the label column. */
	private static final String WRITE_PROMPT = "  Write?" + " ".repeat(10) + "[Y/n]: ";

	private static final String SECRET_QUESTION = "Database password";

	/** A secret has no default: the place of the brackets says that the terminal hides the answer. */
	private static final String SECRET_PROMPT = "  Database password (hidden): ";

	private static final Function<String, Optional<String>> NO_SPACES = value -> value.contains(" ")
			? Optional.of("No spaces, please.") : Optional.empty();

	private static final String GREEN = "\u001B[32m";

	private static final String RED = "\u001B[31m";

	private static final String RESET = "\u001B[0m";

	private static final String NEWLINE = System.lineSeparator();

	private final ScriptedConsoleIo console = new ScriptedConsoleIo();

	private final ConsolePrompter prompter = new ConsolePrompter(console);

	private final ScriptedConsoleIo colorConsole = new ScriptedConsoleIo().showingColors();

	private final ConsolePrompter colorPrompter = new ConsolePrompter(colorConsole);

	@Test
	void choiceReturnsDefaultWhenInputIsEmpty() {
		console.type("");

		assertThat(prompter.choice(QUESTION, MODES, 0)).isZero();
	}

	@Test
	void choiceReturnsIndexWhenNumberIsTyped() {
		console.type(" 2 ");

		assertThat(prompter.choice(QUESTION, MODES, 0)).isEqualTo(1);
	}

	@Test
	void choicePrintsNumberedOptionsAndDefaultBeforeThePrompt() {
		console.type("");

		prompter.choice(QUESTION, MODES, 1);

		assertThat(console.output()).containsSubsequence("  " + QUESTION,
				"    1) Self-host    one company, one database", "    2) Cloud        many tenants", "  Choice [2]: ");
	}

	@Test
	void choiceAsksAgainWhenNumberIsOutOfRange() {
		console.type("7", "1");

		assertThat(prompter.choice(QUESTION, MODES, 0)).isZero();
		assertThat(console.output()).containsOnlyOnce(RANGE_MESSAGE);
		assertThat(count(PROMPT)).isEqualTo(2);
	}

	@Test
	void choiceAsksAgainWhenInputIsNotANumber() {
		console.type("abc", "2");

		assertThat(prompter.choice(QUESTION, MODES, 0)).isEqualTo(1);
		assertThat(console.output()).containsOnlyOnce(RANGE_MESSAGE);
	}

	@Test
	void choicePrintsHelpWhenInputIsQuestionMark() {
		console.type("?", "");

		assertThat(prompter.choice(QUESTION, MODES, 0)).isZero();
		assertThat(console.output()).contains("Self-host: Help for self-host.").contains("Cloud: Help for cloud.")
				.doesNotContain("Please enter");
		assertThat(count(PROMPT)).isEqualTo(2);
	}

	@Test
	void choiceThrowsSetupCancelledWhenInputIsQ() {
		console.type("Q");

		assertThatExceptionOfType(SetupCancelledException.class)
				.isThrownBy(() -> prompter.choice(QUESTION, MODES, 0))
				.withMessage("Setup cancelled. Nothing was written.");
	}

	@Test
	void choiceThrowsSetupCancelledWhenInputEnds() {
		assertThatExceptionOfType(SetupCancelledException.class)
				.isThrownBy(() -> prompter.choice(QUESTION, MODES, 0));
	}

	@Test
	void choiceRejectsDefaultOutsideTheOptions() {
		assertThatIllegalArgumentException().isThrownBy(() -> prompter.choice(QUESTION, MODES, 2));
	}

	@Test
	void textReturnsDefaultWhenInputIsEmpty() {
		console.type("");

		assertThat(prompter.text(DIR_QUESTION, "Help.", "/srv/oc", NO_SPACES)).isEqualTo("/srv/oc");
		assertThat(console.output()).contains(DIR_PROMPT);
	}

	@Test
	void textReturnsTypedValueStripped() {
		console.type("  /data/oc  ");

		assertThat(prompter.text(DIR_QUESTION, "Help.", "/srv/oc", NO_SPACES)).isEqualTo("/data/oc");
	}

	@Test
	void textAsksAgainWhenValidatorRejects() {
		console.type("/with space", "/ok");

		assertThat(prompter.text(DIR_QUESTION, "Help.", "/srv/oc", NO_SPACES)).isEqualTo("/ok");
		assertThat(console.output()).containsOnlyOnce("  ! No spaces, please.");
		assertThat(count(DIR_PROMPT)).isEqualTo(2);
	}

	@Test
	void textValidatesTheDefaultToo() {
		console.type("", "/ok");

		assertThat(prompter.text(DIR_QUESTION, "Help.", "/bad default", NO_SPACES)).isEqualTo("/ok");
		assertThat(console.output()).containsOnlyOnce("  ! No spaces, please.");
	}

	@Test
	void textPrintsHelpWhenInputIsQuestionMark() {
		console.type("?", "");

		assertThat(prompter.text(DIR_QUESTION, "Where the data goes.", "/srv/oc", NO_SPACES)).isEqualTo("/srv/oc");
		assertThat(console.output()).contains("    Where the data goes.");
		assertThat(count(DIR_PROMPT)).isEqualTo(2);
	}

	@Test
	void textThrowsSetupCancelledWhenInputIsQ() {
		console.type("q");

		assertThatExceptionOfType(SetupCancelledException.class)
				.isThrownBy(() -> prompter.text(DIR_QUESTION, "Help.", "/srv/oc", NO_SPACES));
	}

	@Test
	void yesNoReturnsDefaultWhenInputIsEmpty() {
		console.type("");

		assertThat(prompter.yesNo("Write the files?", "help", true)).isTrue();
		assertThat(console.output()).isEqualTo("  Write the files? [Y/n]: ");
	}

	@Test
	void yesNoShowsNoAsDefaultInBrackets() {
		console.type("");

		assertThat(prompter.yesNo("Write the files?", "help", false)).isFalse();
		assertThat(console.output()).isEqualTo("  Write the files? [y/N]: ");
	}

	@Test
	void yesNoAcceptsYesAndNoInAnyCaseAndLength() {
		console.type("Y", "no", " yes ", "N");

		assertThat(prompter.yesNo("Write?", "help", false)).isTrue();
		assertThat(prompter.yesNo("Write?", "help", true)).isFalse();
		assertThat(prompter.yesNo("Write?", "help", false)).isTrue();
		assertThat(prompter.yesNo("Write?", "help", true)).isFalse();
	}

	@Test
	void yesNoAsksAgainWhenInputIsNeither() {
		console.type("maybe", "y");

		assertThat(prompter.yesNo("Write?", "help", true)).isTrue();
		// The scripted console does not echo the input, so the message follows the prompt on the same line.
		assertThat(console.output()).isEqualTo(WRITE_PROMPT + "  ! Please answer y or n.\n" + WRITE_PROMPT);
	}

	@Test
	void yesNoPrintsHelpWhenInputIsQuestionMark() {
		console.type("?", "n");

		assertThat(prompter.yesNo("Write?", "y writes the files.\nn ends the setup.", true)).isFalse();
		assertThat(console.output()).contains("    y writes the files.\n    n ends the setup.\n" + WRITE_PROMPT);
	}

	@Test
	void yesNoThrowsSetupCancelledWhenInputIsQ() {
		console.type("q");

		assertThatExceptionOfType(SetupCancelledException.class)
				.isThrownBy(() -> prompter.yesNo("Write?", "help", true));
	}

	@Test
	void secretAsksAgainWhenTheAnswerIsEmpty() {
		console.type("", "s3cret");

		assertThat(prompter.secret(SECRET_QUESTION)).isEqualTo("s3cret");
		// The scripted console does not echo the input, so the message follows the prompt on the same line.
		assertThat(console.output())
				.isEqualTo(SECRET_PROMPT + "  ! Database password cannot be empty.\n" + SECRET_PROMPT);
		// The terminal shows no answer to this question.
		assertThat(console.linesWithoutEcho()).containsExactly("", "s3cret");
		// The console prints the prompt itself, when the echo is off: an answer that comes at once does not show.
		assertThat(console.promptsWithoutEcho()).containsExactly(SECRET_PROMPT, SECRET_PROMPT);
	}

	@Test
	void secretTakesQAsTextWhenTheAnswerIsQ() {
		console.type("q");

		assertThat(prompter.secret(SECRET_QUESTION)).isEqualTo("q");
	}

	@Test
	void secretKeepsTheSpacesAroundTheAnswer() {
		console.type(" s3 cret ");

		assertThat(prompter.secret(SECRET_QUESTION)).isEqualTo(" s3 cret ");
	}

	@Test
	void secretThrowsSetupCancelledWhenInputEnds() {
		assertThatExceptionOfType(SetupCancelledException.class).isThrownBy(() -> prompter.secret(SECRET_QUESTION));
	}

	@Test
	void textPadsAShortLabelToTheLabelColumn() {
		console.type("");

		prompter.text("Web port", "Help.", "9090", NO_SPACES);

		assertThat(console.output()).isEqualTo("  Web port" + " ".repeat(8) + "[9090]: ");
	}

	@Test
	void answeredPrintsTheLabelTheValueAndTheRemark() {
		prompter.answered("Data directory", "./data", "from setup-values.yml");

		assertThat(console.output()).isEqualTo("  Data directory  ./data   (from setup-values.yml)\n");
	}

	@Test
	void titlePrintsTheTitleOverARule() {
		prompter.title("OpenCelium setup");

		assertThat(console.output()).isEqualTo("  OpenCelium setup\n  " + "-".repeat(74) + "\n");
	}

	@Test
	void stepPrintsTheNumberTheCountAndTheNameOverARule() {
		prompter.step(2, 5, "Web port");

		assertThat(console.output()).isEqualTo("\n  Step 2 of 5: Web port\n  " + "-".repeat(74) + "\n");
	}

	@Test
	void statusLinesStartWithTheirMarkAndIndentTheContinuation() {
		prompter.info("No configuration was found.", "Press Enter to accept.");
		prompter.error("Cannot write x.", "Nothing was written.");
		prompter.success("Configuration written.");
		prompter.progress("Starting OpenCelium...");

		assertThat(console.output()).isEqualTo("""
				  No configuration was found.
				  Press Enter to accept.
				  ! Cannot write x.
				    Nothing was written.
				  OK Configuration written.
				  -> Starting OpenCelium...
				""");
	}

	@Test
	void successPrintsTheLineInGreenWhenTheConsoleShowsColors() {
		colorPrompter.success("MongoDB answers.");

		assertThat(colorConsole.output()).isEqualTo("  " + GREEN + "OK MongoDB answers." + RESET + NEWLINE);
	}

	@Test
	void errorPrintsTheMarkLineInRedAndTheContinuationWithoutColorWhenTheConsoleShowsColors() {
		colorPrompter.error("Connection refused.", "Start MongoDB, then try again.");

		assertThat(colorConsole.output()).isEqualTo("  " + RED + "! Connection refused." + RESET + NEWLINE
				+ "    Start MongoDB, then try again." + NEWLINE);
	}

	@Test
	void badAnswersGetARedProblemLineWhenTheConsoleShowsColors() {
		colorConsole.type("x", "1", "maybe", "y", "a b", "ab", "", "secret");

		colorPrompter.choice(QUESTION, MODES, 0);
		colorPrompter.yesNo("Write?", "Help.", true);
		colorPrompter.text(DIR_QUESTION, "Help.", "/srv/oc", NO_SPACES);
		colorPrompter.secret(SECRET_QUESTION);

		assertThat(colorConsole.output()).containsSubsequence(
				"  " + RED + "! Please enter a number between 1 and 2." + RESET + NEWLINE,
				"  " + RED + "! Please answer y or n." + RESET + NEWLINE,
				"  " + RED + "! No spaces, please." + RESET + NEWLINE,
				"  " + RED + "! Database password cannot be empty." + RESET + NEWLINE);
	}

	@Test
	void statusLinesHaveNoEscapeCodeWhenTheConsoleShowsNoColors() {
		console.type("x", "1", "a b", "ab");

		prompter.success("MongoDB answers.");
		prompter.error("Connection refused.", "Start MongoDB, then try again.");
		prompter.choice(QUESTION, MODES, 0);
		prompter.text(DIR_QUESTION, "Help.", "/srv/oc", NO_SPACES);

		assertThat(console.output()).doesNotContain("\u001B");
	}

	@Test
	void errorShowsABidiControlOfTheMessageAsAQuestionMark() {
		prompter.error("Server says \u202Eeulav.");

		assertThat(console.output()).isEqualTo("  ! Server says ?eulav." + NEWLINE);
	}

	@Test
	void errorShowsAnEscapeCharacterOfTheMessageAsAQuestionMark() {
		prompter.error("Server says \u001B[2J now.", "Line \u0007two.");

		assertThat(console.output()).isEqualTo("  ! Server says ?[2J now." + NEWLINE + "    Line ?two." + NEWLINE);
	}

	@Test
	void errorShowsALineFeedOfTheMessageAsAQuestionMark() {
		colorPrompter.error("Refused.\n  OK MongoDB answers.");

		assertThat(colorConsole.output())
				.isEqualTo("  " + RED + "! Refused.?  OK MongoDB answers." + RESET + NEWLINE);
	}

	@Test
	void everyDisplayMethodShowsControlCharactersAsQuestionMarks() {
		console.type("?", "1", "?", "y", "", "pw", "?", "a b", "");
		var rows = new LinkedHashMap<String, String>();
		rows.put("Data\u001B", "/srv\u001B[41m");
		List<Choice> options = List.of(new Choice("Gen\u001Berate", "a key in /srv\u001B[41m", "Help for /srv\u001B[41m."),
				new Choice("Keep", "the key", "Help."));

		prompter.title("Title\u001B");
		prompter.step(1, 5, "Name\u001B");
		prompter.info("Info\u001B", "More\u0007");
		prompter.success("Done\u001B");
		prompter.progress("Start\u001B");
		prompter.answered("Port\u001B", "90\u001B90", "from \u009B the file");
		prompter.box("Box\u001B", rows);
		prompter.list("Files\u001B", List.of("a\u001B.yml"));
		prompter.print("  line\u001B");
		prompter.choice("Which\u001B key?", options, 0);
		prompter.yesNo("Saved\u001B?", "The key is in /srv\u001B[41m.", false);
		prompter.secret("Pass\u001Bword");
		prompter.text(DIR_QUESTION, "Help\u001B.", "/srv\u001Boc",
				value -> value.contains(" ") ? Optional.of("No \u001B spaces.") : Optional.empty());

		String output = console.output().replace(System.lineSeparator(), "\n");
		assertThat(output.chars().filter(c -> c != '\n')).noneMatch(c -> Character.isISOControl(c));
	}

	@Test
	void problemLineKeepsItsColorWhenTheMessageHasAnEscapeCharacter() {
		colorPrompter.error("Server says \u001B[2J now.");

		assertThat(colorConsole.output()).isEqualTo("  " + RED + "! Server says ?[2J now." + RESET + NEWLINE);
	}

	@Test
	void boxAndListDrawTheFrameAndTheBullets() {
		var rows = new LinkedHashMap<String, String>();
		rows.put("Mode", "self-host");

		prompter.box("Summary", rows);
		prompter.list("Files to write", List.of("a.yml", "b.env"));

		assertThat(console.output()).containsSubsequence("  +-- Summary --", "  |  Mode" + " ".repeat(12) + "self-host",
				"  +--", "  Files to write", "    - a.yml", "    - b.env");
	}

	@Test
	void everyScreenUsesPlainCharactersOnly() {
		console.type("", "");
		var rows = new LinkedHashMap<String, String>();
		rows.put("Mode", "self-host");

		prompter.title("OpenCelium setup");
		prompter.step(1, 5, "Data directory");
		prompter.info("Hello.");
		prompter.error("Failed.", "Nothing was written.");
		prompter.success("Done.");
		prompter.progress("Starting.");
		prompter.box("Summary", rows);
		prompter.list("Files", List.of("a"));
		prompter.text(DIR_QUESTION, "Help.", "/srv/oc", NO_SPACES);
		prompter.yesNo("Write?", "Help.", true);

		assertThat(console.output().chars()).allMatch(c -> c < 128);
	}

	@Test
	void printWritesAPlainLineUnchanged() {
		prompter.print("  hello");

		assertThat(console.output()).isEqualTo("  hello" + System.lineSeparator());
	}

	private int count(String text) {
		String output = console.output();
		int count = 0;
		for (int at = output.indexOf(text); at >= 0; at = output.indexOf(text, at + text.length())) {
			count++;
		}
		return count;
	}

}
