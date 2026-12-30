package io.opencelium.core.tenant;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.logging.LogLevel;
import org.springframework.boot.logging.LoggingSystem;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.TenantTasks;
import io.opencelium.core.testsupport.fixture.TestDocument;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.data.mongodb.core.query.Criteria.where;

/**
 * No operation of the tenant-document access writes a value of its condition or of its change to the application log,
 * also with the log of the data access of Spring and of core at the level DEBUG, as an operator can set it. A value of
 * a tenant document can be a username, an email or a value of an invoker file, which can be a credential. Each test
 * puts a marker into the condition or the change and checks the log for it, not case-sensitive, because a feature can
 * look up a value in lower case.
 */
@MongoIntegrationTest
@ExtendWith(OutputCaptureExtension.class)
class TenantDocumentsLogTest {

	/** The loggers that an operator sets to DEBUG to follow a request. The command log of the driver is not in it. */
	private static final List<String> DEBUG_LOGGERS = List.of("org.springframework.data.mongodb", "io.opencelium");

	private static final String MARKER = "TenantLogMarker7Qz";

	private static final String OWN = TenantId.SELF_HOST.value();

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, TenantDocumentsLogTest.class, () -> dataDir);
	}

	@Autowired
	TenantDocuments documents;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	MongoTemplate mongo;

	@BeforeEach
	void storeTheMarkedDocument() {
		mongo.dropCollection(TestDocument.class);
		mongo.insert(TestDocument.of(OWN, MARKER));
	}

	@Test
	void findOneWritesNoValueOfTheConditionToTheLogWhenTheDataAccessLogIsAtDebug(CapturedOutput output) {
		Optional<TestDocument> found = atDebug(() -> documents.findOne(TestDocument.class, marked()));

		assertThat(found).as("the found document").isPresent();
		assertThat(output.getAll()).as("the log").doesNotContainIgnoringCase(MARKER);
	}

	@Test
	void findWritesNoValueOfTheConditionToTheLogWhenTheDataAccessLogIsAtDebug(CapturedOutput output) {
		List<TestDocument> found = atDebug(() -> documents.find(TestDocument.class, marked()));

		assertThat(found).as("the found documents").hasSize(1);
		assertThat(output.getAll()).as("the log").doesNotContainIgnoringCase(MARKER);
	}

	@Test
	void findFieldsWritesNoValueOfTheConditionToTheLogWhenTheDataAccessLogIsAtDebug(CapturedOutput output) {
		List<Document> found = atDebug(() -> documents.findFields(TestDocument.class, marked(),
				Sort.by(TestDocument.NAME), TestDocument.NAME));

		assertThat(found).as("the found documents").hasSize(1);
		assertThat(output.getAll()).as("the log").doesNotContainIgnoringCase(MARKER);
	}

	@Test
	void findFirstFieldsWritesNoValueOfTheConditionToTheLogWhenTheDataAccessLogIsAtDebug(CapturedOutput output) {
		Optional<Document> found = atDebug(() -> documents.findFirstFields(TestDocument.class, marked(),
				Sort.by(TestDocument.NAME), TestDocument.NAME));

		assertThat(found).as("the found document").isPresent();
		assertThat(output.getAll()).as("the log").doesNotContainIgnoringCase(MARKER);
	}

	@Test
	void findCalculatedFieldsWritesNoValueOfTheConditionToTheLogWhenTheDataAccessLogIsAtDebug(CapturedOutput output) {
		List<Document> found = atDebug(() -> documents.findCalculatedFields(TestDocument.class, marked(),
				Sort.by(TestDocument.NUMBER),
				Map.of(TestDocument.NAME, new Document("$substrCP", List.of("$" + TestDocument.NAME, 0, 1))),
				TestDocument.NUMBER));

		assertThat(found).as("the found documents").hasSize(1);
		assertThat(output.getAll()).as("the log").doesNotContainIgnoringCase(MARKER);
	}

	@Test
	void forEachValueWritesNoValueToTheLogWhenTheDataAccessLogIsAtDebug(CapturedOutput output) {
		List<TestDocument> found = atDebug(() -> {
			List<TestDocument> documentsOfTheValue = new ArrayList<>();
			documents.forEachValue(TestDocument.class, TestDocument.NAME, Set.of(MARKER), Sort.by(TestDocument.NUMBER),
					1, (_, first) -> documentsOfTheValue.addAll(first), _ -> {
					}, TestDocument.NUMBER);
			return documentsOfTheValue;
		});

		assertThat(found).as("the found documents").hasSize(1);
		assertThat(output.getAll()).as("the log").doesNotContainIgnoringCase(MARKER);
	}

	@Test
	void countWritesNoValueOfTheConditionToTheLogWhenTheDataAccessLogIsAtDebug(CapturedOutput output) {
		long count = atDebug(() -> documents.count(TestDocument.class, marked()));

		assertThat(count).as("the count").isEqualTo(1L);
		assertThat(output.getAll()).as("the log").doesNotContainIgnoringCase(MARKER);
	}

	@Test
	void updateWritesNoValueOfTheConditionOrTheChangeToTheLogWhenTheDataAccessLogIsAtDebug(CapturedOutput output) {
		long changed = atDebug(() -> documents.update(TestDocument.class, marked(),
				new Update().set(TestDocument.NAME, MARKER + "-changed").set(TestDocument.NUMBER, 7)));

		assertThat(changed).as("the changed documents").isEqualTo(1L);
		assertThat(output.getAll()).as("the log").doesNotContainIgnoringCase(MARKER);
	}

	@Test
	void findAndModifyWritesNoValueOfTheConditionOrTheChangeToTheLogWhenTheDataAccessLogIsAtDebug(
			CapturedOutput output) {
		Optional<TestDocument> before = atDebug(() -> documents.findAndModify(TestDocument.class, marked(),
				new Update().set(TestDocument.NAME, MARKER + "-changed").set(TestDocument.NUMBER, 7)));

		assertThat(before).as("the document before the change").isPresent();
		assertThat(output.getAll()).as("the log").doesNotContainIgnoringCase(MARKER);
	}

	@Test
	void findAndDeleteWritesNoValueOfTheConditionToTheLogWhenTheDataAccessLogIsAtDebug(CapturedOutput output) {
		Optional<TestDocument> taken = atDebug(() -> documents.findAndDelete(TestDocument.class, marked()));

		assertThat(taken).as("the deleted document").isPresent();
		assertThat(output.getAll()).as("the log").doesNotContainIgnoringCase(MARKER);
	}

	@Test
	void deleteWritesNoValueOfTheConditionToTheLogWhenTheDataAccessLogIsAtDebug(CapturedOutput output) {
		long deleted = atDebug(() -> documents.delete(TestDocument.class, marked()));

		assertThat(deleted).as("the deleted documents").isEqualTo(1L);
		assertThat(output.getAll()).as("the log").doesNotContainIgnoringCase(MARKER);
	}

	@Test
	void insertWritesNoValueOfTheDocumentToTheLogWhenTheDataAccessLogIsAtDebug(CapturedOutput output) {
		TestDocument inserted = atDebug(() -> documents.insert(TestDocument.of(OWN, MARKER + "-new")));

		assertThat(inserted.id()).as("the ID of the new document").isNotNull();
		assertThat(output.getAll()).as("the log").doesNotContainIgnoringCase(MARKER);
	}

	private static Criteria marked() {
		return where(TestDocument.NAME).is(MARKER);
	}

	/**
	 * Runs the step for the self-host tenant with the loggers of {@link #DEBUG_LOGGERS} at the level DEBUG, and sets
	 * the levels of before again after the step.
	 */
	private <T> T atDebug(Supplier<T> step) {
		LoggingSystem logging = LoggingSystem.get(TenantDocumentsLogTest.class.getClassLoader());
		Map<String, LogLevel> configured = new LinkedHashMap<>();
		DEBUG_LOGGERS.forEach(logger -> configured.put(logger,
				logging.getLoggerConfiguration(logger).getConfiguredLevel()));
		try {
			DEBUG_LOGGERS.forEach(logger -> logging.setLogLevel(logger, LogLevel.DEBUG));
			DEBUG_LOGGERS.forEach(logger -> assertThat(logging.getLoggerConfiguration(logger).getEffectiveLevel())
				.as("the level of the log %s", logger).isEqualTo(LogLevel.DEBUG));
			return TenantTasks.call(tenantRunner, TenantId.SELF_HOST, step);
		}
		finally {
			configured.forEach(logging::setLogLevel);
		}
	}

}
