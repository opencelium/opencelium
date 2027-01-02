package io.opencelium.startup.setup.steps;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

import org.junit.jupiter.api.Test;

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

	private static SetupValue<Integer> port() {
		return SetupValue.of("port", "Web port", "help", "9090", text -> Optional.empty(), Integer::valueOf)
				.property(PORT);
	}

	private static SetupValue<String> password() {
		return SetupValue.of("password", "Password", "help", "", text -> Optional.empty(), Function.<String>identity())
				.masked(text -> "****").property(PASSWORD);
	}

}
