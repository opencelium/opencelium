package io.opencelium.core.config.mongo;

import java.util.List;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.mongodb.ConnectionString;
import com.mongodb.MongoCommandException;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.IndexOptions;
import com.mongodb.client.model.Indexes;
import com.mongodb.client.model.Updates;
import org.bson.Document;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import io.opencelium.core.testsupport.LocalMongo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

/**
 * With the command log of the MongoDB driver at {@code DEBUG}, a client of core writes a line for each command and
 * each reply, but no value of a document, also not from the error text of a failed command. Runs against the test
 * server.
 */
class MongoDriverLogTest {

	private static final String COMMAND_LOGGER = "org.mongodb.driver.protocol.command";

	private static final String MARKER = "marker-7f3c9a";

	private final Logger logger = (Logger) LoggerFactory.getLogger(COMMAND_LOGGER);

	private final ListAppender<ILoggingEvent> appender = new ListAppender<>();

	private final MongoClientFactory factory = new MongoClientFactory();

	private Level previousLevel;

	private MongoConnection connection;

	@BeforeEach
	void captureTheCommandLog() {
		var connectionString = new ConnectionString(LocalMongo.uriFor(MongoDriverLogTest.class));
		connection = new MongoConnection(connectionString, connectionString.getDatabase());
		previousLevel = logger.getLevel();
		logger.setLevel(Level.DEBUG);
		appender.start();
		logger.addAppender(appender);
	}

	@AfterEach
	void restoreTheLogAndDropTheDatabase() {
		logger.detachAppender(appender);
		logger.setLevel(previousLevel);
		factory.clientFor(connection).getDatabase(connection.databaseName()).drop();
		factory.close();
	}

	@Test
	void commandLogHoldsNoValueOfADocumentWhenADocumentIsWrittenAndRead() {
		MongoCollection<Document> users = factory.clientFor(connection).getDatabase(connection.databaseName())
			.getCollection("users");

		users.insertOne(new Document("passwordHash", MARKER));
		users.find(Filters.eq("passwordHash", MARKER)).first();

		List<String> lines = appender.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
		assertThat(lines).as("the command log").anyMatch(line -> line.contains("Command \"insert\" succeeded"))
			.anyMatch(line -> line.contains("Command \"find\" succeeded"))
			.noneMatch(line -> line.contains(MARKER));
	}

	/**
	 * A failed command carries the server's exception, and its text quotes the value of the unique index. The filter of
	 * the application writes the line again with only the error code.
	 */
	@Test
	void commandLogHoldsTheErrorCodeButNoValueWhenACommandMeetsADuplicateKey() {
		MongoDriverFailureLogFilter.install();
		MongoCollection<Document> users = factory.clientFor(connection).getDatabase(connection.databaseName())
			.getCollection("users");
		users.createIndex(Indexes.ascending("email"), new IndexOptions().unique(true));
		users.insertOne(new Document("email", MARKER));
		users.insertOne(new Document("email", "other"));

		assertThatExceptionOfType(MongoCommandException.class)
			.isThrownBy(() -> users.findOneAndUpdate(Filters.eq("email", "other"), Updates.set("email", MARKER)));

		assertThat(appender.list).as("the command log")
			.anySatisfy(event -> assertThat(event.getFormattedMessage()).contains("Command \"findAndModify\" failed")
				.endsWith("The server error is 11000 (DuplicateKey)."))
			.allSatisfy(event -> {
				assertThat(event.getFormattedMessage()).doesNotContain(MARKER);
				assertThat(event.getThrowableProxy()).isNull();
			});
	}

}
