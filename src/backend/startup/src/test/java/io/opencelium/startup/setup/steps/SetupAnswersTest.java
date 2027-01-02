package io.opencelium.startup.setup.steps;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.startup.setup.prompt.ConsolePrompter;
import io.opencelium.startup.setup.values.Answer;
import io.opencelium.startup.setup.values.SetupProperty;
import io.opencelium.startup.setup.values.SetupValue;
import io.opencelium.startup.testsupport.fake.ScriptedConsoleIo;
import io.opencelium.startup.testsupport.fixture.ValueSources;

import static org.assertj.core.api.Assertions.assertThat;

/// The answers of a run: the description of a value gives the row of the summary and the text of the files.
class SetupAnswersTest {

	private static final SetupProperty PORT = SetupProperty.number("server.port");

	private static final SetupProperty PASSWORD = SetupProperty.secret("broker.password", "OC_PASSWORD");

	private final ScriptedConsoleIo console = new ScriptedConsoleIo();

	private final ConsolePrompter prompter = new ConsolePrompter(console);

	@Test
	void askGivesTheReadValueAndRecordsItAsTheFilesHaveIt() {
		console.type("08080");
		var answers = new SetupAnswers(ValueSources.typed());

		Integer port = answers.ask(port(), prompter);

		assertThat(port).isEqualTo(8080);
		assertThat(answers.answers()).containsExactly(Answer.given("Web port", "8080", PORT, "8080"));
	}

	@Test
	void askRecordsTheVariableThatGivesTheValue() {
		var answers = new SetupAnswers(ValueSources.environment(Map.of("SERVER_PORT", "8080")));

		answers.ask(port(), prompter);

		assertThat(answers.answers())
				.containsExactly(Answer.fromEnvironment("Web port", "8080", PORT, List.of("SERVER_PORT")));
	}

	@Test
	void askShowsNoSecretOnTheScreenAndInTheRow() {
		var fromFile = new SetupAnswers(ValueSources.file(Path.of("a.yml"), Map.of("password", "s3cret"), true));
		var fromVariable = new SetupAnswers(ValueSources.environment(Map.of("BROKER_PASSWORD", "s3cret")));

		fromFile.ask(password(), prompter);
		fromVariable.ask(password(), prompter);

		assertThat(console.output()).contains("Password        ****   (from a.yml)",
				"Password        ****   (from the environment: BROKER_PASSWORD)").doesNotContain("s3cret");
		assertThat(fromFile.answers()).containsExactly(Answer.given("Password", "****", PASSWORD, "s3cret"));
		assertThat(fromVariable.answers()).extracting(Answer::row)
				.containsExactly("****   (from BROKER_PASSWORD)");
	}

	@Test
	void askRecordsNoAnswerWhenNoFileGetsTheValue() {
		console.type("root");
		var answers = new SetupAnswers(ValueSources.typed());

		String name = answers.ask(SetupValue.of("name", "Name", "help", "admin", text -> Optional.empty(),
				Function.identity()), prompter);

		assertThat(name).isEqualTo("root");
		assertThat(answers.answers()).isEmpty();
	}

	@Test
	void askShowsThreeStarsWhenTheDescriptionOfASecretGivesNoMask() {
		String typed = "Pw-" + UUID.randomUUID();
		var fromVariable = new SetupAnswers(ValueSources.environment(Map.of("BROKER_PASSWORD", typed)));

		fromVariable.ask(passwordWithoutAMask(), prompter);

		assertThat(console.output()).isEqualTo("  Password        ***   (from the environment: BROKER_PASSWORD)\n");
		assertThat(fromVariable.answers()).extracting(Answer::row).containsExactly("***   (from BROKER_PASSWORD)");
	}

	/// The console echoes each other answer. A space at the start or at the end is a part of a password.
	@ParameterizedTest
	@ValueSource(strings = { "q", "?", " a b " })
	void askReadsASecretWithoutEchoAndTakesEachTextAsTyped(String typed) {
		console.type(typed);
		var answers = new SetupAnswers(ValueSources.typed());

		String password = answers.ask(passwordWithoutAMask(), prompter);

		assertThat(password).isEqualTo(typed);
		assertThat(console.linesWithoutEcho()).containsExactly(typed);
		assertThat(answers.answers()).containsExactly(Answer.given("Password", "***", PASSWORD, typed));
	}

	@Test
	void askTakesASecretFromItsSecretVariableWithoutAQuestion() {
		String password = "Pw-" + UUID.randomUUID();
		var answers = new SetupAnswers(ValueSources.environment(Map.of("OC_PASSWORD", password)));

		assertThat(answers.ask(passwordWithoutAMask(), prompter)).isEqualTo(password);

		assertThat(console.output()).isEqualTo("  Password        ***   (from the environment: OC_PASSWORD)\n");
		assertThat(answers.answers())
				.containsExactly(Answer.fromEnvironment("Password", "***", PASSWORD, List.of("OC_PASSWORD")));
	}

	/// The start takes the property too: the placeholder in application.yml has a lower priority.
	@Test
	void askTakesTheVariableOfThePropertyWhenTheSecretVariableIsSetToo() {
		String password = "Pw-" + UUID.randomUUID();
		var answers = new SetupAnswers(
				ValueSources.environment(Map.of("BROKER_PASSWORD", password, "OC_PASSWORD", "Pw-" + UUID.randomUUID())));

		assertThat(answers.ask(passwordWithoutAMask(), prompter)).isEqualTo(password);

		assertThat(answers.answers())
				.containsExactly(Answer.fromEnvironment("Password", "***", PASSWORD, List.of("BROKER_PASSWORD")));
	}

	private static SetupValue<Integer> port() {
		return SetupValue.of("port", "Web port", "help", "9090", text -> Optional.empty(), Integer::valueOf)
				.property(PORT);
	}

	private static SetupValue<String> password() {
		return SetupValue.of("password", "Password", "help", "", text -> Optional.empty(), Function.<String>identity())
				.masked(text -> "****").property(PASSWORD);
	}

	private static SetupValue<String> passwordWithoutAMask() {
		return SetupValue.of("password", "Password", "help", "", text -> Optional.empty(), Function.<String>identity())
				.property(PASSWORD);
	}

}
