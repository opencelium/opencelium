package io.opencelium.core.config.mongo;

import java.util.function.Consumer;
import java.util.stream.Stream;

import com.mongodb.ConnectionString;
import org.bson.Document;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Named;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.index.Index;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;

import io.opencelium.core.testsupport.LocalMongo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.springframework.data.mongodb.core.query.Criteria.where;

/**
 * A template on the database access of core gives a duplicate-key error without the value of the unique index: the
 * message names the collection and the index, and the exception has no cause with the server's text. This is so for an
 * insert, an update and a find-and-modify, which the driver reports in different exceptions. Runs against the test
 * server.
 */
class ValueFreeExceptionTranslatorTest {

	private static final String COLLECTION = "users";

	private static final String INDEX = "email_unique";

	private static final String EMAIL = "email";

	private static final String MARKER = "marker-4b81d2@example.com";

	private static final String OTHER = "other@example.com";

	private final MongoClientFactory factory = new MongoClientFactory();

	private MongoTemplate template;

	private String databaseName;

	@BeforeEach
	void storeTwoUsersWithAUniqueEmail() {
		var connectionString = new ConnectionString(LocalMongo.uriFor(ValueFreeExceptionTranslatorTest.class));
		var connection = new MongoConnection(connectionString, connectionString.getDatabase());
		databaseName = connection.databaseName();
		template = new MongoTemplate(MongoClientFactory.databaseFactory(factory.clientFor(connection), databaseName));
		template.indexOps(COLLECTION).createIndex(new Index().on(EMAIL, Sort.Direction.ASC).unique().named(INDEX));
		template.insert(new Document(EMAIL, MARKER), COLLECTION);
		template.insert(new Document(EMAIL, OTHER), COLLECTION);
	}

	@AfterEach
	void dropTheDatabase() {
		template.getDb().drop();
		factory.close();
	}

	@ParameterizedTest
	@MethodSource("writesOfTheTakenEmail")
	void duplicateKeyErrorNamesTheIndexButNotTheValueWhenAWriteMeetsTheUniqueIndex(Consumer<MongoTemplate> write) {
		assertThatExceptionOfType(DuplicateKeyException.class).isThrownBy(() -> write.accept(template))
			.withMessage("Duplicate key in the collection " + databaseName + "." + COLLECTION + " on the index " + INDEX)
			.withNoCause();
	}

	static Stream<Named<Consumer<MongoTemplate>>> writesOfTheTakenEmail() {
		Query other = Query.query(where(EMAIL).is(OTHER));
		Update toTaken = Update.update(EMAIL, MARKER);
		return Stream.of(
				Named.of("insert", mongo -> mongo.insert(new Document(EMAIL, MARKER), COLLECTION)),
				Named.of("update", mongo -> mongo.updateFirst(other, toTaken, COLLECTION)),
				Named.of("find-and-modify", mongo -> mongo.findAndModify(other, toTaken, Document.class, COLLECTION)));
	}

}
