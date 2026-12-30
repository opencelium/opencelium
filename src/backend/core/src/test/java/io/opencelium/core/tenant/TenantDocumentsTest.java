package io.opencelium.core.tenant;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.domain.Sort;
import org.springframework.data.mapping.MappingException;
import org.springframework.data.mongodb.UncategorizedMongoDbException;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.index.Index;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.TenantTasks;
import io.opencelium.core.testsupport.fixture.TestDocument;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.entry;
import static org.assertj.core.api.Assertions.fail;
import static org.assertj.core.util.Throwables.getStackTrace;
import static org.junit.jupiter.params.provider.Arguments.arguments;
import static org.springframework.data.mongodb.core.query.Criteria.where;

/**
 * The tenant-document access limits each operation to the current tenant. In the self-host mode the 1 database holds
 * the documents of 2 tenant IDs: the test writes them with the plain template, then reads, changes and deletes them
 * through the access for the self-host tenant, also with the read and delete in 1 operation. A document of the other
 * tenant stays as it is. The read of named fields gives each matching document of the current tenant with its ID and
 * the named fields only, in the order of the sort, and it refuses a read without a field name before a query. The read of
 * the first document does the same for only 1 document. The read with calculated fields gives each matching document, and
 * also each field that the database calculates. The read
 * of named fields with an action gives each document to the action before it reads the documents after it, and it asks
 * the database for a small number of documents at a time, because the documents of 1 answer are in memory together. The
 * read of whole documents with an action does the same. The change of 1 document in 1 operation gives the document as it
 * was before the change, only for a document of the current tenant, and it refuses the changes that the change of many
 * documents refuses.
 * <p>
 * A stored document that lacks a field or has a field of the wrong type is damaged. Each operation that gives a whole
 * document then stops with an exception that names the document type and holds no stored value, also not in a cause,
 * because a log line can show the exception with each cause.
 */
@MongoIntegrationTest
class TenantDocumentsTest {

	/** The field of the ID of a document in the database. */
	private static final String ID = "_id";

	private static final Consumer<String> NONE_IS_DAMAGED = id -> fail("The document " + id + " is damaged.");

	private static final String OWN = TenantId.SELF_HOST.value();

	private static final String OTHER = "other";

	/** A stored value that no exception can hold. */
	private static final String MARKER = "TenantDamageMarker4Kx";

	/** The expression of the database for the first 2 characters of the name. */
	private static final Document FIRST_CHARACTERS_OF_THE_NAME = new Document("$substrCP",
			List.of("$" + TestDocument.NAME, 0, 2));

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, TenantDocumentsTest.class, () -> dataDir);
	}

	@Autowired
	TenantDocuments documents;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	MongoTemplate mongo;

	@BeforeEach
	void removeDocuments() {
		mongo.dropCollection(TestDocument.class);
	}

	@Test
	void findOneGivesNoDocumentWhenTheDocumentIsOfAnotherTenant() {
		store(OTHER, "shared");

		Optional<TestDocument> found = asSelfHost(() -> documents.findOne(TestDocument.class, named("shared")));

		assertThat(found).isEmpty();
	}

	@Test
	void findGivesOnlyTheDocumentsOfTheCurrentTenantWhenTwoTenantsHaveDocuments() {
		store(OWN, "a");
		store(OTHER, "b");
		store(OWN, "c");

		List<TestDocument> found = asSelfHost(() -> documents.find(TestDocument.class, new Criteria()));

		assertThat(found).extracting(TestDocument::name).containsExactlyInAnyOrder("a", "c");
		assertThat(found).extracting(TestDocument::tenantId).containsOnly(OWN);
	}

	@Test
	void findFieldsGivesOnlyTheDocumentsOfTheCurrentTenantWhenAnotherTenantHasMatchingDocuments() {
		mongo.insert(new TestDocument(null, OWN, "x", 1));
		mongo.insert(new TestDocument(null, OTHER, "x", 2));
		mongo.insert(new TestDocument(null, OTHER, "x", 3));

		List<Document> found = asSelfHost(() -> documents.findFields(TestDocument.class, named("x"),
				Sort.by(TestDocument.NUMBER), TestDocument.NUMBER));

		assertThat(found).extracting(document -> document.get(TestDocument.NUMBER)).containsExactly(1);
	}

	@Test
	void findFieldsGivesTheDocumentsInTheOrderOfTheSortWhenTheInsertOrderDiffers() {
		store(OWN, "b");
		store(OWN, "c");
		store(OWN, "a");

		List<Document> ascending = asSelfHost(() -> documents.findFields(TestDocument.class, new Criteria(),
				Sort.by(TestDocument.NAME), TestDocument.NAME));
		List<Document> descending = asSelfHost(() -> documents.findFields(TestDocument.class, new Criteria(),
				Sort.by(Sort.Direction.DESC, TestDocument.NAME), TestDocument.NAME));

		assertThat(ascending).as("the documents in the ascending order")
			.extracting(document -> document.getString(TestDocument.NAME))
			.containsExactly("a", "b", "c");
		assertThat(descending).as("the documents in the descending order")
			.extracting(document -> document.getString(TestDocument.NAME))
			.containsExactly("c", "b", "a");
	}

	/** Each stored document also holds the tenant ID, the number and the type hint that the template writes. */
	@Test
	void findFieldsGivesOnlyTheIdAndTheNamedFieldsWhenTheDocumentsHaveMoreFields() {
		TestDocument first = mongo.insert(new TestDocument(null, OWN, "a", 1));
		TestDocument second = mongo.insert(new TestDocument(null, OWN, "b", 2));
		assertThat(mongo.getCollection(TestDocument.COLLECTION).find().first()).as("a stored document")
			.containsKeys(TenantDocument.TENANT_ID, TestDocument.NUMBER);

		List<Document> found = asSelfHost(() -> documents.findFields(TestDocument.class, new Criteria(),
				Sort.by(TestDocument.NAME), TestDocument.NAME));

		assertThat(found).as("the found documents")
			.hasSize(2)
			.allSatisfy(document -> assertThat(document.keySet()).as("the fields of a found document")
				.containsExactlyInAnyOrder(ID, TestDocument.NAME));
		assertThat(found).extracting(document -> String.valueOf(document.get(ID)))
			.containsExactly(first.id(), second.id());
		assertThat(found).extracting(document -> document.getString(TestDocument.NAME)).containsExactly("a", "b");
	}

	/** The first document of all tenants is the one of the other tenant. 2 documents of the current tenant have 1 name. */
	@Test
	void findFirstFieldsGivesOnlyTheFirstDocumentOfTheCurrentTenantInTheOrderOfTheSort() {
		mongo.insert(new TestDocument(null, OWN, "b", 1));
		mongo.insert(new TestDocument(null, OWN, "a", 3));
		TestDocument first = mongo.insert(new TestDocument(null, OWN, "a", 2));
		mongo.insert(new TestDocument(null, OTHER, "a", 1));

		Optional<Document> found = asSelfHost(() -> documents.findFirstFields(TestDocument.class, new Criteria(),
				Sort.by(TestDocument.NAME, TestDocument.NUMBER), TestDocument.NAME));

		assertThat(found).as("the found document").hasValueSatisfying(document -> {
			assertThat(document.keySet()).as("the fields").containsExactlyInAnyOrder(ID, TestDocument.NAME);
			assertThat(String.valueOf(document.get(ID))).isEqualTo(first.id());
		});
	}

	@Test
	void findFirstFieldsGivesNothingWhenOnlyAnotherTenantHasAMatchingDocument() {
		store(OTHER, "x");

		Optional<Document> found = asSelfHost(() -> documents.findFirstFields(TestDocument.class, named("x"),
				Sort.by(TestDocument.NAME), TestDocument.NAME));

		assertThat(found).as("the found document").isEmpty();
	}

	/** The first 2 characters of the name are calculated by the database, in the place of the name. */
	@Test
	void findCalculatedFieldsGivesTheNamedAndTheCalculatedFieldsOfTheCurrentTenantInTheOrderOfTheSort() {
		TestDocument second = mongo.insert(new TestDocument(null, OWN, "beta", 2));
		TestDocument first = mongo.insert(new TestDocument(null, OWN, "alpha", 1));
		mongo.insert(new TestDocument(null, OWN, "gamma", 3));
		mongo.insert(new TestDocument(null, OTHER, "alpha", 1));

		List<Document> found = asSelfHost(() -> documents.findCalculatedFields(TestDocument.class,
				where(TestDocument.NUMBER).lt(3), Sort.by(TestDocument.NUMBER),
				Map.of(TestDocument.NAME, FIRST_CHARACTERS_OF_THE_NAME), TestDocument.NUMBER));

		assertThat(found).as("the found documents")
			.hasSize(2)
			.allSatisfy(document -> assertThat(document.keySet()).as("the fields of a found document")
				.containsExactlyInAnyOrder(ID, TestDocument.NUMBER, TestDocument.NAME));
		assertThat(found).extracting(document -> String.valueOf(document.get(ID)))
			.containsExactly(first.id(), second.id());
		assertThat(found).extracting(document -> document.getString(TestDocument.NAME)).containsExactly("al", "be");
	}

	@Test
	void findCalculatedFieldsGivesEachMatchingDocumentWhenTheReadHasNoSort() {
		store(OWN, "alpha");
		store(OWN, "beta");

		List<Document> found = asSelfHost(() -> documents.findCalculatedFields(TestDocument.class, new Criteria(),
				Sort.unsorted(), Map.of(TestDocument.NAME, FIRST_CHARACTERS_OF_THE_NAME), TestDocument.NUMBER));

		assertThat(found).extracting(document -> document.getString(TestDocument.NAME))
			.containsExactlyInAnyOrder("al", "be");
	}

	@Test
	void forEachFieldsGivesTheIdAndTheNamedFieldsOfTheDocumentsOfTheCurrentTenantWhenAnotherTenantHasOnesToo() {
		TestDocument own = mongo.insert(new TestDocument(null, OWN, "x", 1));
		mongo.insert(new TestDocument(null, OTHER, "x", 2));
		mongo.insert(new TestDocument(null, OWN, "y", 3));
		List<Document> found = new ArrayList<>();

		asSelfHost(() -> {
			documents.forEachFields(TestDocument.class, named("x"), found::add, TestDocument.NAME);
			return null;
		});

		assertThat(found).as("the documents of the action").singleElement().satisfies(document -> {
			assertThat(document.keySet()).as("the fields").containsExactlyInAnyOrder(ID, TestDocument.NAME);
			assertThat(String.valueOf(document.get(ID))).isEqualTo(own.id());
		});
	}

	/**
	 * Each answer holds 10 documents or less; without a limit in the read, the first answer of MongoDB holds 101. The
	 * action deletes all documents at the first one, so the read finds none for its next answer. A read that collects the
	 * documents before the action would give all 300.
	 */
	@Test
	void forEachFieldsReadsTheNextDocumentsAfterTheActionWhenMoreDocumentsMatchThanOneAnswerHolds() {
		mongo.insert(IntStream.range(0, 300).mapToObj(number -> TestDocument.of(OWN, "name-" + number)).toList(),
				TestDocument.class);
		List<Document> found = new ArrayList<>();

		asSelfHost(() -> {
			documents.forEachFields(TestDocument.class, new Criteria(), document -> {
				if (found.isEmpty()) {
					assertThat(documents.delete(TestDocument.class, new Criteria())).as("the deleted documents")
						.isEqualTo(300L);
				}
				found.add(document);
			}, TestDocument.NAME);
			return null;
		});

		assertThat(found).as("the documents of the action").isNotEmpty().hasSizeLessThanOrEqualTo(10);
	}

	@Test
	void forEachGivesOnlyTheMatchingDocumentsOfTheCurrentTenantWhenAnotherTenantHasOnesToo() {
		TestDocument own = mongo.insert(new TestDocument(null, OWN, "x", 1));
		mongo.insert(new TestDocument(null, OTHER, "x", 2));
		mongo.insert(new TestDocument(null, OWN, "y", 3));
		List<TestDocument> found = new ArrayList<>();

		asSelfHost(() -> {
			documents.forEach(TestDocument.class, named("x"), found::add);
			return null;
		});

		assertThat(found).as("the documents of the action").containsExactly(own);
	}

	/** The action deletes all documents at the first one, as in the test of the read of named fields. */
	@Test
	void forEachReadsTheNextDocumentsAfterTheActionWhenMoreDocumentsMatchThanOneAnswerHolds() {
		mongo.insert(IntStream.range(0, 300).mapToObj(number -> TestDocument.of(OWN, "name-" + number)).toList(),
				TestDocument.class);
		List<TestDocument> found = new ArrayList<>();

		asSelfHost(() -> {
			documents.forEach(TestDocument.class, new Criteria(), document -> {
				if (found.isEmpty()) {
					assertThat(documents.delete(TestDocument.class, new Criteria())).as("the deleted documents")
						.isEqualTo(300L);
				}
				found.add(document);
			});
			return null;
		});

		assertThat(found).as("the documents of the action").isNotEmpty().hasSizeLessThanOrEqualTo(10);
	}

	/** The text {@code $name} is also the name of a field in an expression of the database. */
	@Test
	void forEachValueGivesTheFirstDocumentsOfEachValueOfTheCurrentTenantInTheOrderOfTheSort() {
		mongo.insert(new TestDocument(null, OWN, "x", 3));
		TestDocument first = mongo.insert(new TestDocument(null, OWN, "x", 1));
		TestDocument second = mongo.insert(new TestDocument(null, OWN, "x", 2));
		TestDocument other = mongo.insert(new TestDocument(null, OWN, "$name", 4));
		mongo.insert(new TestDocument(null, OWN, "z", 5));
		mongo.insert(new TestDocument(null, OTHER, "x", 0));
		mongo.insert(new TestDocument(null, OTHER, "of-the-other-tenant", 0));
		Map<String, List<TestDocument>> found = new HashMap<>();

		asSelfHost(() -> {
			documents.forEachValue(TestDocument.class, TestDocument.NAME, Set.of("x", "$name", "of-the-other-tenant"),
					Sort.by(TestDocument.NUMBER), 2, found::put, NONE_IS_DAMAGED, TestDocument.NUMBER);
			return null;
		});

		assertThat(found).as("the documents of each value")
			.containsOnly(entry("x", List.of(withoutTheOtherFields(first), withoutTheOtherFields(second))),
					entry("$name", List.of(withoutTheOtherFields(other))), entry("of-the-other-tenant", List.of()));
	}

	@Test
	void forEachValueLeavesOutADamagedDocumentAndGivesItsId() {
		TestDocument damaged = mongo.insert(new TestDocument(null, OWN, "x", 1));
		damage(new Document("$set", new Document(TestDocument.NUMBER, MARKER)));
		TestDocument readable = mongo.insert(new TestDocument(null, OWN, "x", 2));
		Map<String, List<TestDocument>> found = new HashMap<>();
		List<String> notReadable = new ArrayList<>();

		asSelfHost(() -> {
			documents.forEachValue(TestDocument.class, TestDocument.NAME, Set.of("x"), Sort.by(TestDocument.NUMBER), 2,
					found::put, notReadable::add, TestDocument.NUMBER);
			return null;
		});

		assertThat(found).as("the documents of each value")
			.containsOnly(entry("x", List.of(withoutTheOtherFields(readable))));
		assertThat(notReadable).as("the IDs of the damaged documents").containsExactly(damaged.id());
	}

	/** The database refuses the limit 0. */
	@Test
	void forEachValueStopsAndReportsNoDamagedDocumentWhenTheDatabaseRefusesTheRead() {
		store(OWN, "x");
		Map<String, List<TestDocument>> found = new HashMap<>();

		assertThatExceptionOfType(UncategorizedMongoDbException.class).isThrownBy(() -> asSelfHost(() -> {
			documents.forEachValue(TestDocument.class, TestDocument.NAME, Set.of("x"), Sort.by(TestDocument.NUMBER), 0,
					found::put, NONE_IS_DAMAGED, TestDocument.NUMBER);
			return null;
		}));

		assertThat(found).as("the documents of the action").isEmpty();
	}

	private static TestDocument withoutTheOtherFields(TestDocument document) {
		return new TestDocument(document.id(), null, null, document.number());
	}

	@Test
	void countIgnoresTheDocumentsOfAnotherTenantWhenTheConditionMatchesThem() {
		store(OWN, "x");
		store(OTHER, "x");
		store(OTHER, "x");

		long count = asSelfHost(() -> documents.count(TestDocument.class, named("x")));

		assertThat(count).isEqualTo(1);
	}

	@Test
	void countUpToGivesTheLimitWhenMoreDocumentsOfTheCurrentTenantMatch() {
		store(OWN, "x");
		store(OWN, "x");
		store(OWN, "x");
		store(OTHER, "x");
		store(OTHER, "x");

		assertThat(asSelfHost(() -> documents.countUpTo(TestDocument.class, named("x"), 2))).as("the limit 2")
			.isEqualTo(2);
		assertThat(asSelfHost(() -> documents.countUpTo(TestDocument.class, named("x"), 4))).as("the limit 4")
			.isEqualTo(3);
	}

	/** The database client takes the limit 0 as no limit, so such a count would read each matching document. */
	@Test
	void countUpToThrowsIllegalArgumentExceptionWhenTheLimitIsBelow1() {
		assertThatIllegalArgumentException()
			.isThrownBy(() -> asSelfHost(() -> documents.countUpTo(TestDocument.class, named("x"), 0)));
	}

	@Test
	void updateChangesNoDocumentOfAnotherTenantWhenTheConditionMatchesIt() {
		store(OWN, "x");
		store(OTHER, "x");

		long changed = asSelfHost(
				() -> documents.update(TestDocument.class, named("x"), new Update().set(TestDocument.NUMBER, 7)));

		assertThat(changed).isEqualTo(1);
		assertThat(storedOf(OWN)).extracting(TestDocument::number).containsExactly(7);
		assertThat(storedOf(OTHER)).extracting(TestDocument::number).containsExactly(0);
	}

	@Test
	void deleteRemovesNoDocumentOfAnotherTenantWhenTheConditionMatchesIt() {
		store(OWN, "x");
		store(OTHER, "x");

		long deleted = asSelfHost(() -> documents.delete(TestDocument.class, named("x")));

		assertThat(deleted).isEqualTo(1);
		assertThat(storedOf(OWN)).isEmpty();
		assertThat(storedOf(OTHER)).hasSize(1);
	}

	@Test
	void findAndDeleteGivesAndDeletesTheDocumentOfTheCurrentTenantWhenTheConditionMatchesIt() {
		store(OWN, "x");
		store(OTHER, "x");

		Optional<TestDocument> taken = asSelfHost(() -> documents.findAndDelete(TestDocument.class, named("x")));

		assertThat(taken).hasValueSatisfying(document -> {
			assertThat(document.tenantId()).isEqualTo(OWN);
			assertThat(document.name()).isEqualTo("x");
		});
		assertThat(storedOf(OWN)).isEmpty();
		assertThat(storedOf(OTHER)).hasSize(1);
	}

	@Test
	void findAndDeleteGivesAndDeletesNoDocumentOfAnotherTenantWhenTheConditionMatchesIt() {
		store(OTHER, "x");

		Optional<TestDocument> taken = asSelfHost(() -> documents.findAndDelete(TestDocument.class, named("x")));

		assertThat(taken).isEmpty();
		assertThat(storedOf(OTHER)).hasSize(1);
	}

	@Test
	void findAndDeleteGivesNoDocumentWhenItIsTheSecondCallForTheDocument() {
		store(OWN, "x");
		Optional<TestDocument> first = asSelfHost(() -> documents.findAndDelete(TestDocument.class, named("x")));

		Optional<TestDocument> second = asSelfHost(() -> documents.findAndDelete(TestDocument.class, named("x")));

		assertThat(first).as("the document of the first call").isPresent();
		assertThat(second).as("the document of the second call").isEmpty();
	}

	@Test
	void findAndModifyGivesTheDocumentBeforeTheChangeAndChangesTheDocumentOfTheCurrentTenantOnly() {
		store(OWN, "x");
		store(OTHER, "x");

		Optional<TestDocument> before = asSelfHost(() -> documents.findAndModify(TestDocument.class, named("x"),
				new Update().set(TestDocument.NUMBER, 7)));

		assertThat(before).hasValueSatisfying(document -> {
			assertThat(document.tenantId()).isEqualTo(OWN);
			assertThat(document.number()).as("the number before the change").isZero();
		});
		assertThat(storedOf(OWN)).singleElement().satisfies(stored -> assertThat(stored.number()).isEqualTo(7));
		assertThat(storedOf(OTHER)).singleElement().satisfies(stored -> assertThat(stored.number()).isZero());
	}

	@Test
	void findAndModifyGivesNoDocumentAndChangesNothingWhenTheConditionMatchesOnlyADocumentOfAnotherTenant() {
		store(OTHER, "x");

		Optional<TestDocument> before = asSelfHost(() -> documents.findAndModify(TestDocument.class, named("x"),
				new Update().set(TestDocument.NUMBER, 7)));

		assertThat(before).isEmpty();
		assertThat(storedOf(OTHER)).singleElement().satisfies(stored -> assertThat(stored.number()).isZero());
	}

	@Test
	void findAndModifyChangesOneDocumentAndGivesItsOldNumberWhenTwoDocumentsMatch() {
		store(OWN, "x");
		store(OWN, "x");

		Optional<TestDocument> before = asSelfHost(() -> documents.findAndModify(TestDocument.class, named("x"),
				new Update().inc(TestDocument.NUMBER, 1)));

		assertThat(before).isPresent();
		assertThat(storedOf(OWN)).extracting(TestDocument::number).containsExactlyInAnyOrder(0, 1);
	}

	/** The second call gets the document as the first call left it: each call gives the document that it changed. */
	@Test
	void findAndModifyGivesTheDocumentThatTheFirstCallLeftWhenTheSecondCallChangesItAgain() {
		store(OWN, "x");
		asSelfHost(() -> documents.findAndModify(TestDocument.class, named("x"), new Update().set(TestDocument.NUMBER, 1)));

		Optional<TestDocument> second = asSelfHost(() -> documents.findAndModify(TestDocument.class, named("x"),
				new Update().set(TestDocument.NUMBER, 2)));

		assertThat(second).hasValueSatisfying(document -> assertThat(document.number()).isEqualTo(1));
	}

	@Test
	void findAndModifyStopsAndChangesNothingWhenTheChangeNamesTheFieldTenantId() {
		store(OWN, "x");

		assertThatIllegalArgumentException()
				.isThrownBy(() -> asSelfHost(() -> documents.findAndModify(TestDocument.class, named("x"),
						new Update().set(TenantDocument.TENANT_ID, OTHER))))
				.withMessageContaining(TenantDocument.TENANT_ID);
		assertThat(storedOf(OWN)).hasSize(1);
		assertThat(storedOf(OTHER)).isEmpty();
	}

	@Test
	void findAndModifyStopsAndChangesNothingWhenTheChangeHasArrayFilters() {
		store(OWN, "x");
		Update change = new Update().set(TestDocument.NUMBER, 7).filterArray(where("element").is(1));

		assertThatIllegalArgumentException()
			.isThrownBy(() -> asSelfHost(() -> documents.findAndModify(TestDocument.class, named("x"), change)))
			.withMessageContaining("array filters");
		assertThat(storedOf(OWN)).singleElement().satisfies(stored -> assertThat(stored.number()).isZero());
	}

	@Test
	void insertStoresTheDocumentWhenItHoldsTheCurrentTenant() {
		TestDocument inserted = asSelfHost(() -> documents.insert(TestDocument.of(OWN, "new")));

		assertThat(inserted.id()).isNotNull();
		assertThat(storedOf(OWN)).singleElement().satisfies(stored -> {
			assertThat(stored.id()).isEqualTo(inserted.id());
			assertThat(stored.name()).isEqualTo("new");
		});
	}

	@Test
	void insertGivesADuplicateKeyErrorWithoutTheValueWhenTheDocumentMeetsAUniqueIndex() {
		String marker = "marker-c51f07";
		mongo.indexOps(TestDocument.class).createIndex(new Index().on(TestDocument.NAME, Sort.Direction.ASC).unique());
		store(OWN, marker);

		assertThatExceptionOfType(DuplicateKeyException.class)
			.isThrownBy(() -> asSelfHost(() -> documents.insert(TestDocument.of(OWN, marker))))
			.withMessageNotContaining(marker)
			.withNoCause();
	}

	@Test
	void insertStopsWhenTheDocumentHoldsAnotherTenant() {
		assertThatIllegalArgumentException()
				.isThrownBy(() -> asSelfHost(() -> documents.insert(TestDocument.of(OTHER, "new"))))
				.withMessageContaining("'" + OTHER + "'").withMessageContaining("'" + OWN + "'");
		assertThat(mongo.count(new Query(), TestDocument.class)).isZero();
	}

	@Test
	void insertStopsWhenTheDocumentHoldsNoTenant() {
		assertThatIllegalArgumentException()
				.isThrownBy(() -> asSelfHost(() -> documents.insert(TestDocument.of(null, "new"))))
				.withMessageContaining("no tenant");
		assertThat(mongo.count(new Query(), TestDocument.class)).isZero();
	}

	/** The access runs a change on the collection itself, and it would leave out the array filters of a change. */
	@Test
	void updateStopsAndChangesNothingWhenTheChangeHasArrayFilters() {
		store(OWN, "x");
		Update change = new Update().set(TestDocument.NUMBER, 7).filterArray(where("element").is(1));

		assertThatIllegalArgumentException()
			.isThrownBy(() -> asSelfHost(() -> documents.update(TestDocument.class, named("x"), change)))
			.withMessageContaining("array filters");
		assertThat(storedOf(OWN)).singleElement().satisfies(stored -> assertThat(stored.number()).isZero());
	}

	@Test
	void updateStopsWhenTheChangeNamesTheFieldTenantId() {
		store(OWN, "x");

		assertThatIllegalArgumentException()
				.isThrownBy(() -> asSelfHost(() -> documents.update(TestDocument.class, named("x"),
						new Update().set(TenantDocument.TENANT_ID, OTHER))))
				.withMessageContaining(TenantDocument.TENANT_ID);
		assertThat(storedOf(OWN)).hasSize(1);
		assertThat(storedOf(OTHER)).isEmpty();
	}

	@Test
	void updateStopsWhenTheChangeRenamesAFieldToTenantId() {
		// A rename names its new field only in its value; the tenant ID would take the value of the old field.
		mongo.insert(new Document(TenantDocument.TENANT_ID, OWN).append(TestDocument.NAME, "x")
				.append(TestDocument.NUMBER, 0).append("legacyTenant", OTHER), TestDocument.COLLECTION);

		assertThatIllegalArgumentException()
				.isThrownBy(() -> asSelfHost(() -> documents.update(TestDocument.class, named("x"),
						new Update().rename("legacyTenant", TenantDocument.TENANT_ID))))
				.withMessageContaining(TenantDocument.TENANT_ID);
		assertThat(storedOf(OWN)).hasSize(1);
		assertThat(storedOf(OTHER)).isEmpty();
	}

	@ParameterizedTest
	@MethodSource("changesThatNameTenantIdInAPlainMap")
	void updateStopsWhenAChangeFromADocumentNamesTenantIdInAPlainMap(Update change) {
		// A change made from a document can hold a plain map in place of a BSON document for its operator.
		mongo.insert(new Document(TenantDocument.TENANT_ID, OWN).append(TestDocument.NAME, "x")
				.append(TestDocument.NUMBER, 0).append("legacyTenant", OTHER), TestDocument.COLLECTION);

		assertThatIllegalArgumentException()
				.isThrownBy(() -> asSelfHost(() -> documents.update(TestDocument.class, named("x"), change)))
				.withMessageContaining(TenantDocument.TENANT_ID);
		assertThat(storedOf(OWN)).hasSize(1);
		assertThat(storedOf(OTHER)).isEmpty();
	}

	static Stream<Update> changesThatNameTenantIdInAPlainMap() {
		return Stream.of(Update.fromDocument(new Document("$set", Map.of(TenantDocument.TENANT_ID, OTHER))),
				Update.fromDocument(new Document("$rename", Map.of("legacyTenant", TenantDocument.TENANT_ID))));
	}

	@Test
	void findStopsBeforeAQueryWhenNoTenantIsBound() {
		// MongoDB refuses this condition, so an operation that sends the query ends with the error of the server.
		Criteria refusedByTheServer = where(TestDocument.NAME).is(new Document("$noSuchOperator", 1));
		assertThatExceptionOfType(DataAccessException.class)
				.isThrownBy(() -> mongo.find(new Query(refusedByTheServer), TestDocument.class));

		assertThatExceptionOfType(NoCurrentTenantException.class)
				.isThrownBy(() -> documents.find(TestDocument.class, refusedByTheServer));
	}

	@Test
	void findFieldsStopsBeforeAQueryWhenNoTenantIsBound() {
		// MongoDB refuses this condition, so an operation that sends the query ends with the error of the server.
		Criteria refusedByTheServer = where(TestDocument.NAME).is(new Document("$noSuchOperator", 1));
		assertThatExceptionOfType(DataAccessException.class)
				.isThrownBy(() -> mongo.find(new Query(refusedByTheServer), TestDocument.class));

		assertThatExceptionOfType(NoCurrentTenantException.class).isThrownBy(() -> documents
			.findFields(TestDocument.class, refusedByTheServer, Sort.by(TestDocument.NAME), TestDocument.NAME));
	}

	/** A read without a field name has no projection, and MongoDB would give each whole document. */
	@Test
	void findFieldsThrowsIllegalArgumentExceptionBeforeAQueryWhenItNamesNoField() {
		store(OWN, "a");
		// MongoDB refuses this condition, so a read that sends the query ends with the error of the server.
		Criteria refusedByTheServer = where(TestDocument.NAME).is(new Document("$noSuchOperator", 1));
		assertThatExceptionOfType(DataAccessException.class)
				.isThrownBy(() -> mongo.find(new Query(refusedByTheServer), TestDocument.class));

		assertThatIllegalArgumentException().isThrownBy(() -> asSelfHost(
				() -> documents.findFields(TestDocument.class, refusedByTheServer, Sort.by(TestDocument.NAME))));
	}

	@Test
	void findFirstFieldsStopsBeforeAQueryWhenNoTenantIsBoundOrWhenItNamesNoField() {
		// MongoDB refuses this condition, so a read that sends the query ends with the error of the server.
		Criteria refusedByTheServer = where(TestDocument.NAME).is(new Document("$noSuchOperator", 1));
		assertThatExceptionOfType(DataAccessException.class)
				.isThrownBy(() -> mongo.find(new Query(refusedByTheServer), TestDocument.class));

		assertThatExceptionOfType(NoCurrentTenantException.class).isThrownBy(() -> documents
			.findFirstFields(TestDocument.class, refusedByTheServer, Sort.by(TestDocument.NAME), TestDocument.NAME));
		assertThatIllegalArgumentException().isThrownBy(() -> asSelfHost(
				() -> documents.findFirstFields(TestDocument.class, refusedByTheServer, Sort.by(TestDocument.NAME))));
	}

	@Test
	void findCalculatedFieldsStopsBeforeAQueryWhenNoTenantIsBoundOrWhenItNamesNoField() {
		// MongoDB refuses this condition, so a read that sends the query ends with the error of the server.
		Criteria refusedByTheServer = where(TestDocument.NAME).is(new Document("$noSuchOperator", 1));
		Map<String, Document> calculated = Map.of(TestDocument.NAME, FIRST_CHARACTERS_OF_THE_NAME);
		assertThatExceptionOfType(DataAccessException.class)
				.isThrownBy(() -> mongo.find(new Query(refusedByTheServer), TestDocument.class));

		assertThatExceptionOfType(NoCurrentTenantException.class).isThrownBy(() -> documents.findCalculatedFields(
				TestDocument.class, refusedByTheServer, Sort.unsorted(), calculated, TestDocument.NUMBER));
		assertThatIllegalArgumentException().isThrownBy(() -> asSelfHost(() -> documents
			.findCalculatedFields(TestDocument.class, refusedByTheServer, Sort.unsorted(), calculated)));
	}

	@Test
	void forEachFieldsStopsBeforeAQueryWhenNoTenantIsBoundOrWhenItNamesNoField() {
		// MongoDB refuses this condition, so a read that sends the query ends with the error of the server.
		Criteria refusedByTheServer = where(TestDocument.NAME).is(new Document("$noSuchOperator", 1));
		List<Document> found = new ArrayList<>();
		assertThatExceptionOfType(DataAccessException.class)
				.isThrownBy(() -> mongo.find(new Query(refusedByTheServer), TestDocument.class));

		assertThatExceptionOfType(NoCurrentTenantException.class).isThrownBy(() -> documents
			.forEachFields(TestDocument.class, refusedByTheServer, found::add, TestDocument.NAME));
		assertThatIllegalArgumentException().isThrownBy(() -> asSelfHost(() -> {
			documents.forEachFields(TestDocument.class, refusedByTheServer, found::add);
			return null;
		}));
	}

	@Test
	void forEachStopsBeforeAQueryWhenNoTenantIsBound() {
		// MongoDB refuses this condition, so a read that sends the query ends with the error of the server.
		Criteria refusedByTheServer = where(TestDocument.NAME).is(new Document("$noSuchOperator", 1));
		List<TestDocument> found = new ArrayList<>();
		assertThatExceptionOfType(DataAccessException.class)
				.isThrownBy(() -> mongo.find(new Query(refusedByTheServer), TestDocument.class));

		assertThatExceptionOfType(NoCurrentTenantException.class)
				.isThrownBy(() -> documents.forEach(TestDocument.class, refusedByTheServer, found::add));
	}

	@Test
	void forEachValueStopsWhenNoTenantIsBoundOrWhenItNamesNoField() {
		store(OWN, "x");
		Map<String, List<TestDocument>> found = new HashMap<>();

		assertThatExceptionOfType(NoCurrentTenantException.class)
			.isThrownBy(() -> documents.forEachValue(TestDocument.class, TestDocument.NAME, Set.of("x"),
					Sort.by(TestDocument.NUMBER), 1, found::put, NONE_IS_DAMAGED, TestDocument.NUMBER));
		assertThatIllegalArgumentException().isThrownBy(() -> asSelfHost(() -> {
			documents.forEachValue(TestDocument.class, TestDocument.NAME, Set.of("x"), Sort.by(TestDocument.NUMBER), 1,
					found::put, NONE_IS_DAMAGED);
			return null;
		}));
		assertThat(found).as("the documents of the action").isEmpty();
	}

	@Test
	void findAndDeleteStopsBeforeAQueryWhenNoTenantIsBound() {
		// MongoDB refuses this condition, so an operation that sends the query ends with the error of the server.
		Criteria refusedByTheServer = where(TestDocument.NAME).is(new Document("$noSuchOperator", 1));
		assertThatExceptionOfType(DataAccessException.class)
				.isThrownBy(() -> mongo.findAndRemove(new Query(refusedByTheServer), TestDocument.class));

		assertThatExceptionOfType(NoCurrentTenantException.class)
				.isThrownBy(() -> documents.findAndDelete(TestDocument.class, refusedByTheServer));
	}

	@Test
	void findAndModifyStopsBeforeAQueryWhenNoTenantIsBound() {
		// MongoDB refuses this condition, so an operation that sends the query ends with the error of the server.
		Criteria refusedByTheServer = where(TestDocument.NAME).is(new Document("$noSuchOperator", 1));
		assertThatExceptionOfType(DataAccessException.class)
				.isThrownBy(() -> mongo.findAndModify(new Query(refusedByTheServer),
						new Update().set(TestDocument.NUMBER, 7), TestDocument.class));

		assertThatExceptionOfType(NoCurrentTenantException.class).isThrownBy(() -> documents
			.findAndModify(TestDocument.class, refusedByTheServer, new Update().set(TestDocument.NUMBER, 7)));
	}

	/** Without the number, Spring Data cannot make the document, and the text of its exception lists each other value. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("operationsThatGiveAWholeDocument")
	void operationStopsWithoutAStoredValueInTheExceptionWhenTheDocumentLacksAField(String operation,
			Function<TenantDocuments, Object> call) {
		store(OWN, MARKER);
		damage(new Document("$unset", new Document(TestDocument.NUMBER, 1)));

		assertThatExceptionOfType(MappingException.class)
			.isThrownBy(() -> asSelfHost(() -> call.apply(documents)))
			.withMessageContaining("TestDocument")
			.withNoCause()
			.satisfies(failure -> assertThat(getStackTrace(failure)).doesNotContain(MARKER));
	}

	static Stream<Arguments> operationsThatGiveAWholeDocument() {
		Function<TenantDocuments, Object> findOne = access -> access.findOne(TestDocument.class, new Criteria());
		Function<TenantDocuments, Object> find = access -> access.find(TestDocument.class, new Criteria());
		Function<TenantDocuments, Object> forEach = access -> {
			List<TestDocument> found = new ArrayList<>();
			access.forEach(TestDocument.class, new Criteria(), found::add);
			return found;
		};
		Function<TenantDocuments, Object> findAndModify = access -> access.findAndModify(TestDocument.class,
				new Criteria(), new Update().set(TestDocument.NAME, "new"));
		Function<TenantDocuments, Object> findAndDelete = access -> access.findAndDelete(TestDocument.class,
				new Criteria());
		return Stream.of(arguments("findOne", findOne), arguments("find", find),
				arguments("forEach", forEach), arguments("findAndModify", findAndModify),
				arguments("findAndDelete", findAndDelete));
	}

	/** The text of the exception of a conversion repeats the value that has the wrong type. */
	@Test
	void findOneStopsWithoutAStoredValueInTheExceptionWhenAFieldHasTheWrongType() {
		store(OWN, "a");
		damage(new Document("$set", new Document(TestDocument.NUMBER, MARKER)));

		assertThatExceptionOfType(MappingException.class)
			.isThrownBy(() -> asSelfHost(() -> documents.findOne(TestDocument.class, new Criteria())))
			.withMessageContaining("TestDocument")
			.withNoCause()
			.satisfies(failure -> assertThat(getStackTrace(failure)).doesNotContain(MARKER));
	}

	private <T> T asSelfHost(Supplier<T> step) {
		return TenantTasks.call(tenantRunner, TenantId.SELF_HOST, step);
	}

	private static Criteria named(String name) {
		return where(TestDocument.NAME).is(name);
	}

	/** Writes with the plain template, without the access: the test data of 2 tenants. */
	private void store(String tenantId, String name) {
		mongo.insert(TestDocument.of(tenantId, name));
	}

	/** Changes the only stored document in the database itself, so that it does not have the form of its type any more. */
	private void damage(Document change) {
		long changed = mongo.getCollection(TestDocument.COLLECTION).updateOne(new Document(), change).getModifiedCount();
		assertThat(changed).as("the damaged document").isEqualTo(1L);
	}

	/** Reads with the plain template, without the access. */
	private List<TestDocument> storedOf(String tenantId) {
		return mongo.find(new Query(where(TenantDocument.TENANT_ID).is(tenantId)), TestDocument.class);
	}

}
