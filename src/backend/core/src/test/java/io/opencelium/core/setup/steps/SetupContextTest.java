package io.opencelium.core.setup.steps;

import org.junit.jupiter.api.Test;

import io.opencelium.core.config.mongo.MongoConnection;
import io.opencelium.core.config.mongo.StaticMongoConnectionResolver;
import io.opencelium.startup.BootstrapPropertyException;
import io.opencelium.startup.setup.exit.SetupFailedException;
import io.opencelium.startup.testsupport.fixture.ValueSources;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

/**
 * The context parses the URI that the user chose at the first read and keeps the connection, so a mongodb+srv URI
 * reads DNS once; a new URI replaces it. A URI that the start would not accept stops the setup with the message of
 * the start.
 */
class SetupContextTest {

	private final SetupContext context = new SetupContext(ValueSources.typed());

	@Test
	void twoReadsOfTheChosenUriGiveTheSameConnection() {
		context.setMongoUri("mongodb://db.example:27017/oc_chosen");

		MongoConnection first = context.mongoConnection();

		assertThat(context.mongoConnection()).isSameAs(first);
		assertThat(first.databaseName()).isEqualTo("oc_chosen");
	}

	@Test
	void aNewUriReplacesTheConnectionOfTheEarlierUri() {
		context.setMongoUri("mongodb://db.example:27017/oc_first");
		context.mongoConnection();

		context.setMongoUri("mongodb://db.example:27017/oc_second");

		assertThat(context.mongoConnection().databaseName()).isEqualTo("oc_second");
	}

	@Test
	void aUriThatTheStartRefusesStopsWithTheMessageOfTheStart() {
		String uri = "mongodb://oc:p@ss@db.example/opencelium";
		String startMessage = assertThatExceptionOfType(BootstrapPropertyException.class)
				.isThrownBy(() -> StaticMongoConnectionResolver.parseUri(uri)).actual().getMessage();
		context.setMongoUri(uri);

		SetupFailedException ex = assertThatExceptionOfType(SetupFailedException.class)
				.isThrownBy(context::mongoConnection).actual();

		assertThat(ex.exitCode()).isEqualTo(SetupFailedException.FAILURE_EXIT_CODE);
		assertThat(ex.getMessage()).isEqualTo(startMessage);
	}

}
