package io.opencelium.startup.setup.values;

import java.util.List;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// What an answer writes into the files. A secret is only in the env file, and never in the text of the answer.
class AnswerTest {

	private static final SetupProperty URI = SetupProperty.secret("spring.mongodb.uri", "OC_MONGO_URI");

	@Test
	void toStringNeverShowsThePassword() {
		Answer answer = Answer.given("MongoDB", "mongodb://oc:****@db.example/opencelium", URI,
				"mongodb://oc:s3cret@db.example/opencelium");

		assertThat(answer.toString()).doesNotContain("s3cret").contains("mongodb://oc:****@db.example/opencelium");
	}

	@Test
	void aSecretGivesAPlaceholderAndAnEntry() {
		Answer answer = Answer.given("MongoDB", "mongodb://db.example", URI, "mongodb://oc:s3cret@db.example");

		assertThat(answer.ymlValue()).contains("${OC_MONGO_URI}");
		assertThat(answer.envName()).contains("OC_MONGO_URI");
		assertThat(answer.placeholderVariable()).isEmpty();
	}

	@Test
	void aSecretOfItsOwnVariableKeepsThePlaceholderWithoutAnEntry() {
		Answer answer = Answer.fromEnvironment("MongoDB", "mongodb://db.example", URI, List.of("OC_MONGO_URI"));

		assertThat(answer.ymlValue()).contains("${OC_MONGO_URI}");
		assertThat(answer.envName()).isEmpty();
		assertThat(answer.placeholderVariable()).contains("OC_MONGO_URI");
	}

	@Test
	void aSecretOfAnotherVariableWritesNothing() {
		Answer answer = Answer.fromEnvironment("MongoDB", "mongodb://db.example", URI, List.of("SPRING_MONGODB_URI"));

		assertThat(answer.ymlValue()).isEmpty();
		assertThat(answer.envName()).isEmpty();
		assertThat(answer.placeholderVariable()).isEmpty();
	}

	@Test
	void aNumberIsANumberInTheYmlFile() {
		assertThat(Answer.given("Web port", "9090", SetupProperty.number("server.port"), "9090").ymlValue())
				.contains(9090);
	}

	@Test
	void anAnswerInNoFileWritesNothing() {
		Answer answer = Answer.inNoFile("Master key", "the variable OC_MASTER_KEY", List.of("OC_MASTER_KEY"));

		assertThat(answer.ymlValue()).isEmpty();
		assertThat(answer.envName()).isEmpty();
	}

}
