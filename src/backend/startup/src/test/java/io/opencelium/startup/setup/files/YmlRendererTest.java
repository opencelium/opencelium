package io.opencelium.startup.setup.files;

import java.util.List;

import org.junit.jupiter.api.Test;

import io.opencelium.startup.setup.values.Answer;
import io.opencelium.startup.setup.values.SetupProperty;
import io.opencelium.startup.testsupport.fixture.ValueSources;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The text of application.yml: a fixed header line, then the answers in the spelling Boot reads, and the block of the
 * product last. A secret is the placeholder of the variable that the env file gives. A value that an environment
 * variable gives has no line: the environment stays its only source.
 */
class YmlRendererTest {

	private static final SetupProperty MODE = SetupProperty.text("opencelium.deployment-mode");

	private static final SetupProperty DATA_DIR = SetupProperty.path("opencelium.data-dir");

	private static final SetupProperty PORT = SetupProperty.number("server.port");

	private static final SetupProperty MONGODB_URI = SetupProperty.secret("spring.mongodb.uri", "OC_MONGO_URI");

	private static final Answer MODE_ANSWER = Answer.given("Mode", "self-host", MODE, "self-host");

	private static final Answer DATA_DIR_ANSWER = Answer.given("Data directory", "/srv/oc/data", DATA_DIR,
			"/srv/oc/data");

	private static final Answer PORT_ANSWER = Answer.given("Web port", "9090", PORT, "9090");

	private static final Answer MONGODB_ANSWER = Answer.given("MongoDB", "mongodb://oc:****@db.example/opencelium",
			MONGODB_URI, "mongodb://oc:s3cret@db.example/opencelium");

	@Test
	void renderWritesFixedHeaderLine() {
		assertThat(render(MODE_ANSWER, DATA_DIR_ANSWER, PORT_ANSWER, MONGODB_ANSWER))
				.startsWith("# Written by OpenCelium setup. To run the setup again: java -jar oc-app.jar setup\n");
	}

	@Test
	void renderWritesBlockStyleWithTwoSpaceIndent() {
		assertThat(render(MODE_ANSWER, DATA_DIR_ANSWER, PORT_ANSWER, MONGODB_ANSWER)).isEqualTo("""
				# Written by OpenCelium setup. To run the setup again: java -jar oc-app.jar setup
				server:
				  port: 9090
				spring:
				  mongodb:
				    uri: ${OC_MONGO_URI}
				opencelium:
				  deployment-mode: self-host
				  data-dir: /srv/oc/data
				""");
	}

	@Test
	void renderWritesTwoPropertiesOfOneGroupIntoOneBlock() {
		Answer database = Answer.given("Database", "oc", SetupProperty.text("spring.mongodb.database"), "oc");

		assertThat(render(MONGODB_ANSWER, database)).endsWith("""
				setup
				spring:
				  mongodb:
				    uri: ${OC_MONGO_URI}
				    database: oc
				""");
	}

	@Test
	void renderLeavesOutPortAndDataDirectoryWhenTheEnvironmentGivesThem() {
		String yml = render(MODE_ANSWER,
				Answer.fromEnvironment("Data directory", "/srv/oc/data", DATA_DIR, List.of("OPENCELIUM_DATADIR")),
				Answer.fromEnvironment("Web port", "8080", PORT, List.of("SERVER_PORT")), MONGODB_ANSWER);

		assertThat(yml).isEqualTo("""
				# Written by OpenCelium setup. To run the setup again: java -jar oc-app.jar setup
				spring:
				  mongodb:
				    uri: ${OC_MONGO_URI}
				opencelium:
				  deployment-mode: self-host
				""");
	}

	@Test
	void renderWritesNoOpenceliumBlockWhenTheEnvironmentGivesEachOfItsValues() {
		String yml = render(Answer.fromEnvironment("Mode", "self-host", MODE, List.of("OPENCELIUM_DEPLOYMENTMODE")),
				Answer.fromEnvironment("Data directory", "/srv/oc/data", DATA_DIR, List.of("OPENCELIUM_DATADIR")),
				Answer.given("Web port", "8080", PORT, "8080"), MONGODB_ANSWER);

		assertThat(yml).isEqualTo("""
				# Written by OpenCelium setup. To run the setup again: java -jar oc-app.jar setup
				server:
				  port: 8080
				spring:
				  mongodb:
				    uri: ${OC_MONGO_URI}
				""");
	}

	private static String render(Answer... answers) {
		return YmlRenderer.render(ValueSources.NAMES, List.of(answers));
	}

}
