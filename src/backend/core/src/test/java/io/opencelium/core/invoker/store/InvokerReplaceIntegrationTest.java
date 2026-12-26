package io.opencelium.core.invoker.store;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import java.util.stream.IntStream;

import com.jayway.jsonpath.JsonPath;
import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.skyscreamer.jsonassert.JSONAssert;
import org.skyscreamer.jsonassert.JSONCompareMode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.logging.LogLevel;
import org.springframework.boot.logging.LoggingSystem;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.index.IndexField;
import org.springframework.data.mongodb.core.index.IndexInfo;
import org.springframework.mock.web.MockPart;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.authz.Roles;
import io.opencelium.core.invoker.upload.InvokerFile;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.InvokerChanges;
import io.opencelium.core.testsupport.InvokerRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.fixture.InvokerFiles;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * An upload of an invoker name that the owner uses already, not case-sensitive, keeps a new invoker with the name,
 * {@code _} and the lowest available number: {@code Example Desk_2}, then {@code Example Desk_3}. Its item has the
 * result {@code created}, a new invoker key and exactly 1 warning, {@code name-in-use} with its fixed message. A later
 * file of 1 upload with the same invoker name also gets a number. The name with the number has 100 characters or
 * less. Only the invokers of the owner count: the invoker of another OpenCelium user with the name gives no number.
 * <p>
 * With the query parameter {@code replace=true}, a file replaces the invoker of the owner with its invoker name: the
 * item has the result {@code replaced} and the invoker key of the replaced invoker, the document keeps that key, its
 * revision gets 1 more, and the read gives the parts of the new file and its invoker name. Only {@code replace=true}
 * permits a replace: with {@code replace=false}, the file gets a number as without the parameter. A file with an
 * invoker name that no invoker of the owner has is a new invoker, also with {@code replace=true}, and a later file of
 * the upload with the same name gets a number and does not replace again. The invoker of another OpenCelium user with
 * the name stays as it is.
 * <p>
 * The database keeps the invoker names of 1 owner unique with the unique index
 * {@value #NAME_INDEX}, so that 2 uploads of 1 invoker name at the same time keep each invoker with its own name.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class InvokerReplaceIntegrationTest {

	private static final String COLLECTION = "invokers";

	private static final String NAME_INDEX = "tenantId_owner_nameKey_unique";

	private static final String DESK = "Example Desk";

	/** The number of files of each of the 2 uploads at the same time. */
	private static final int FILES_OF_A_RACE = 10;

	/** The longest time of 1 upload of the race, far above its normal time. */
	private static final long RACE_TIMEOUT_SECONDS = 60;

	/**
	 * The loggers that an operator sets to DEBUG to follow a request. The command log of the MongoDB driver is not in
	 * the list, as in the log test of the upload.
	 */
	private static final List<String> DEBUG_LOGGERS = List.of("org.springframework.data.mongodb", "io.opencelium");

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, InvokerReplaceIntegrationTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	@Autowired
	InvokerService invokers;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	@Test
	void uploadGivesTheNameWithTheNextNumberAndTheWarningNameInUseWhenTheOwnerUploadsTheNameAgain() throws Exception {
		LoggedInUser user = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String first = InvokerRequests.keysOf(upload(user, file("desk.xml", DESK))).get(0);

		MvcTestResult second = upload(user, file("desk-copy.xml", DESK));
		MvcTestResult third = upload(user, file("desk-copy-2.xml", DESK));

		String secondKey = InvokerRequests.keysOf(second).get(0);
		String thirdKey = InvokerRequests.keysOf(third).get(0);
		assertThat(List.of(first, secondKey, thirdKey)).as("the invoker keys").doesNotHaveDuplicates();
		JSONAssert.assertEquals("[" + UploadItems.createdWithNameInUse("desk-copy.xml", secondKey, DESK + "_2") + "]",
				LoginRequests.bodyOf(second), JSONCompareMode.STRICT);
		JSONAssert.assertEquals("[" + UploadItems.createdWithNameInUse("desk-copy-2.xml", thirdKey, DESK + "_3") + "]",
				LoginRequests.bodyOf(third), JSONCompareMode.STRICT);
		Document stored = stored(secondKey);
		assertThat(stored.get("name")).as("the stored invoker name").isEqualTo(DESK + "_2");
		assertThat(stored.get("nameKey")).as("the stored name key").isEqualTo("example desk_2");
		assertThat(revisionOf(stored)).as("the revision of the new invoker").isEqualTo(1L);
		assertThat(stored(first).get("name")).as("the invoker name of the first invoker").isEqualTo(DESK);
		assertThat(keptInvokersOf(user)).as("the kept invokers of the user").isEqualTo(3L);
	}

	@Test
	void uploadGivesANumberToEachLaterFileWithTheSameNameWhenOneUploadHasTheNameThreeTimes() throws Exception {
		LoggedInUser user = LoginRequests.logInANewUser(mvc, tenantRunner, documents);

		MvcTestResult upload = upload(user, file("a.xml", DESK), file("b.xml", DESK), file("c.xml", DESK));

		List<String> keys = InvokerRequests.keysOf(upload);
		assertThat(keys).as("the invoker keys").hasSize(3).doesNotHaveDuplicates();
		JSONAssert.assertEquals("[" + UploadItems.created("a.xml", keys.get(0), DESK) + ", "
				+ UploadItems.createdWithNameInUse("b.xml", keys.get(1), DESK + "_2") + ", "
				+ UploadItems.createdWithNameInUse("c.xml", keys.get(2), DESK + "_3") + "]",
				LoginRequests.bodyOf(upload), JSONCompareMode.STRICT);
	}

	@Test
	void uploadGivesTheUploadedNameWithANumberWhenTheNameDiffersFromTheNameInUseOnlyInTheCaseOfItsLetters()
			throws Exception {
		LoggedInUser user = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		upload(user, file("desk.xml", DESK));

		MvcTestResult upload = upload(user, file("upper.xml", "EXAMPLE DESK"));

		String key = InvokerRequests.keysOf(upload).get(0);
		JSONAssert.assertEquals("[" + UploadItems.createdWithNameInUse("upper.xml", key, "EXAMPLE DESK_2") + "]",
				LoginRequests.bodyOf(upload), JSONCompareMode.STRICT);
	}

	@Test
	void uploadGivesTheLowestAvailableNumberWhenTheOwnerHasTheNameWithAHigherNumber() throws Exception {
		LoggedInUser user = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		MvcTestResult start = upload(user, file("desk.xml", DESK), file("desk-3.xml", DESK + "_3"));
		JSONAssert.assertEquals("[{ \"name\": \"" + DESK + "\", \"result\": \"created\" }, { \"name\": \"" + DESK
				+ "_3\", \"result\": \"created\" }]", LoginRequests.bodyOf(start), JSONCompareMode.LENIENT);

		MvcTestResult second = upload(user, file("second.xml", DESK));
		MvcTestResult third = upload(user, file("third.xml", DESK));

		JSONAssert.assertEquals("[" + UploadItems.createdWithNameInUse("second.xml",
				InvokerRequests.keysOf(second).get(0), DESK + "_2") + "]", LoginRequests.bodyOf(second),
				JSONCompareMode.STRICT);
		JSONAssert.assertEquals("[" + UploadItems.createdWithNameInUse("third.xml",
				InvokerRequests.keysOf(third).get(0), DESK + "_4") + "]", LoginRequests.bodyOf(third),
				JSONCompareMode.STRICT);
	}

	@Test
	void uploadCutsTheNameTo100CharactersWithTheNumberWhenTheNameInUseHas100Characters() throws Exception {
		LoggedInUser user = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String longName = "D".repeat(100);
		upload(user, file("long.xml", longName));

		MvcTestResult upload = upload(user, file("long-copy.xml", longName));

		String key = InvokerRequests.keysOf(upload).get(0);
		String numbered = "D".repeat(98) + "_2";
		JSONAssert.assertEquals("[" + UploadItems.createdWithNameInUse("long-copy.xml", key, numbered) + "]",
				LoginRequests.bodyOf(upload), JSONCompareMode.STRICT);
		assertThat(stored(key).get("name")).as("the stored invoker name").isEqualTo(numbered);
	}

	/** The JSON form of the read is the form of the file, with the name with the number and nothing else changed. */
	@Test
	void readGivesTheNameWithTheNumberWhenCoreNumbersTheNameAtTheUpload() throws Exception {
		LoggedInUser user = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		upload(user, file("desk.xml", DESK));
		String key = InvokerRequests.keysOf(upload(user, file("desk-copy.xml", DESK))).get(0);

		MvcTestResult read = InvokerRequests.read(mvc, user.sessionJwt(), key);

		assertThat(read).as("the read of the invoker with the number").hasStatusOk();
		JSONAssert.assertEquals("the JSON form of the invoker with the number",
				InvokerChanges.withIcon(InvokerFiles.exampleJsonForm()
					.replace("\"name\": \"" + DESK + "\"", "\"name\": \"" + DESK + "_2\""), null),
				LoginRequests.bodyOf(read), JSONCompareMode.STRICT);
	}

	@Test
	void uploadGivesNoNumberToTheFirstFileAndANumberToTheSecondFileWhenAnotherOpenCeliumUserHasTheName()
			throws Exception {
		LoggedInUser other = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String otherKey = InvokerRequests.keysOf(upload(other, file("desk.xml", DESK))).get(0);

		MvcTestResult upload = upload(owner, file("desk.xml", DESK), file("desk-copy.xml", DESK));

		List<String> keys = InvokerRequests.keysOf(upload);
		assertThat(keys).as("the invoker keys of the owner").doesNotContain(otherKey);
		JSONAssert.assertEquals("[" + UploadItems.created("desk.xml", keys.get(0), DESK) + ", "
				+ UploadItems.createdWithNameInUse("desk-copy.xml", keys.get(1), DESK + "_2") + "]",
				LoginRequests.bodyOf(upload), JSONCompareMode.STRICT);
		assertThat(keptInvokersOf(other)).as("the kept invokers of the other user").isEqualTo(1L);
		assertThat(stored(otherKey).get("name")).as("the invoker name of the other user").isEqualTo(DESK);
	}

	@Test
	void uploadWithReplaceGivesReplacedWithTheSameKeyAndKeepsThePartsOfTheNewFileWhenTheOwnerHasTheName()
			throws Exception {
		LoggedInUser user = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String key = InvokerRequests.keysOf(upload(user, file("desk.xml", DESK))).get(0);

		MvcTestResult replace = InvokerRequests.uploadWithReplace(mvc, user.sessionJwt(),
				InvokerRequests.xmlFile("desk-v2.xml", trackerNamed(DESK)));

		assertThat(replace).hasStatusOk();
		JSONAssert.assertEquals("[" + UploadItems.replaced("desk-v2.xml", key, DESK) + "]",
				LoginRequests.bodyOf(replace), JSONCompareMode.STRICT);
		assertThat(keptInvokersOf(user)).as("the kept invokers of the user").isEqualTo(1L);
		Document stored = stored(key);
		assertThat(revisionOf(stored)).as("the revision after 1 replace").isEqualTo(2L);
		assertThat(stored.get("owner")).as("the owner").isEqualTo(user.userId());
		assertThat(stored.get("tenantId")).as("the tenant").isEqualTo(TenantId.SELF_HOST.value());
		assertThat(stored.get("name")).as("the invoker name").isEqualTo(DESK);
		assertThat(stored.get("nameKey")).as("the name key").isEqualTo("example desk");
		MvcTestResult read = InvokerRequests.read(mvc, user.sessionJwt(), key);
		assertThat(read).as("the read of the replaced invoker").hasStatusOk();
		JSONAssert.assertEquals("the JSON form of the new file",
				InvokerChanges.withIcon(trackerJsonFormNamed(DESK), null), LoginRequests.bodyOf(read),
				JSONCompareMode.STRICT);
	}

	@Test
	void uploadWithReplaceAddsOneToTheRevisionWhenTheOwnerReplacesTheInvokerTwoTimes() {
		LoggedInUser user = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String key = InvokerRequests.keysOf(upload(user, file("desk.xml", DESK))).get(0);

		replace(user, file("desk-v2.xml", DESK));
		replace(user, file("desk-v3.xml", DESK));

		assertThat(revisionOf(stored(key))).as("the revision after 2 replaces").isEqualTo(3L);
		assertThat(keptInvokersOf(user)).as("the kept invokers of the user").isEqualTo(1L);
	}

	@Test
	void uploadWithReplaceGivesReplacedWithTheSameKeyWhenTheNameDiffersFromTheNameInUseOnlyInTheCaseOfItsLetters()
			throws Exception {
		LoggedInUser user = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String key = InvokerRequests.keysOf(upload(user, file("desk.xml", DESK))).get(0);

		MvcTestResult replace = replace(user, file("upper.xml", "EXAMPLE DESK"));

		JSONAssert.assertEquals("[" + UploadItems.replaced("upper.xml", key, "EXAMPLE DESK") + "]",
				LoginRequests.bodyOf(replace), JSONCompareMode.STRICT);
		assertThat(keptInvokersOf(user)).as("the kept invokers of the user").isEqualTo(1L);
		Document stored = stored(key);
		assertThat(stored.get("name")).as("the invoker name of the new file").isEqualTo("EXAMPLE DESK");
		assertThat(stored.get("nameKey")).as("the name key").isEqualTo("example desk");
	}

	/** Only {@code replace=true} permits a replace, so {@code replace=false} gives the same result as no parameter. */
	@Test
	void uploadGivesTheNameWithANumberAndTheWarningNameInUseAndNoReplaceWhenReplaceIsFalse() throws Exception {
		LoggedInUser user = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String key = InvokerRequests.keysOf(upload(user, file("desk.xml", DESK))).get(0);

		MvcTestResult upload = InvokerRequests.uploadWithQuery(mvc, user.sessionJwt(), "replace=false",
				file("desk-copy.xml", DESK));

		assertThat(upload).hasStatusOk();
		String newKey = InvokerRequests.keysOf(upload).get(0);
		assertThat(newKey).as("the invoker key of the new invoker").isNotEqualTo(key);
		JSONAssert.assertEquals("[" + UploadItems.createdWithNameInUse("desk-copy.xml", newKey, DESK + "_2") + "]",
				LoginRequests.bodyOf(upload), JSONCompareMode.STRICT);
		assertThat(revisionOf(stored(key))).as("the revision of the first invoker").isEqualTo(1L);
		assertThat(keptInvokersOf(user)).as("the kept invokers of the user").isEqualTo(2L);
	}

	/**
	 * With {@code replace=true}, there is nothing to replace for a name that no invoker of the owner has, so its file
	 * is a new invoker without a warning.
	 */
	@Test
	void uploadWithReplaceGivesCreatedWithoutAWarningWhenTheOwnerHasNoInvokerWithTheName() throws Exception {
		LoggedInUser user = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String key = InvokerRequests.keysOf(upload(user, file("own.xml", "Own Desk"))).get(0);

		MvcTestResult replace = replace(user, file("fresh.xml", "Fresh Desk"), file("own-v2.xml", "Own Desk"));

		List<String> keys = InvokerRequests.keysOf(replace);
		assertThat(keys.get(0)).as("the invoker key of the new invoker").isNotEqualTo(key);
		JSONAssert.assertEquals("[" + UploadItems.created("fresh.xml", keys.get(0), "Fresh Desk") + ", "
				+ UploadItems.replaced("own-v2.xml", key, "Own Desk") + "]", LoginRequests.bodyOf(replace),
				JSONCompareMode.STRICT);
		assertThat(keptInvokersOf(user)).as("the kept invokers of the user").isEqualTo(2L);
	}

	@Test
	void uploadWithReplaceGivesANumberAndNoSecondReplaceWhenALaterFileOfTheUploadHasTheSameName() throws Exception {
		LoggedInUser user = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String key = InvokerRequests.keysOf(upload(user, file("desk.xml", DESK))).get(0);

		MvcTestResult replace = replace(user, file("a.xml", DESK), file("b.xml", DESK));

		List<String> keys = InvokerRequests.keysOf(replace);
		assertThat(keys.get(1)).as("the invoker key of the later file").isNotEqualTo(key);
		JSONAssert.assertEquals("[" + UploadItems.replaced("a.xml", key, DESK) + ", "
				+ UploadItems.createdWithNameInUse("b.xml", keys.get(1), DESK + "_2") + "]",
				LoginRequests.bodyOf(replace), JSONCompareMode.STRICT);
		assertThat(revisionOf(stored(key))).as("the revision of the replaced invoker").isEqualTo(2L);
		assertThat(keptInvokersOf(user)).as("the kept invokers of the user").isEqualTo(2L);
	}

	@Test
	void uploadWithReplaceKeepsTheInvokerOfAnotherOpenCeliumUserWhenTheOwnerUploadsItsName() throws Exception {
		LoggedInUser other = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String otherKey = InvokerRequests.keysOf(upload(other, file("desk.xml", DESK))).get(0);
		String ownKey = InvokerRequests.keysOf(upload(owner, file("own.xml", "Own Desk"))).get(0);

		MvcTestResult replace = replace(owner, file("desk.xml", DESK), file("own-v2.xml", "Own Desk"));

		List<String> keys = InvokerRequests.keysOf(replace);
		assertThat(keys.get(0)).as("the invoker key of the new invoker").isNotEqualTo(otherKey);
		JSONAssert.assertEquals("[" + UploadItems.created("desk.xml", keys.get(0), DESK) + ", "
				+ UploadItems.replaced("own-v2.xml", ownKey, "Own Desk") + "]", LoginRequests.bodyOf(replace),
				JSONCompareMode.STRICT);
		Document others = stored(otherKey);
		assertThat(others.get("owner")).as("the owner of the invoker of the other user").isEqualTo(other.userId());
		assertThat(revisionOf(others)).as("the revision of the invoker of the other user").isEqualTo(1L);
		assertThat(keptInvokersOf(other)).as("the kept invokers of the other user").isEqualTo(1L);
	}

	/**
	 * The 2 uploads start together at a barrier, and each has {@value #FILES_OF_A_RACE} files with 1 invoker name, so
	 * the 2 threads try to keep the same names many times. 1 core handles 1 invoker request of a user at a time, but 2
	 * cores can handle 2 uploads of the user at the same time. So the test calls the service, which has no line.
	 */
	@Test
	void uploadKeepsEachInvokerWithItsOwnNameWhenTwoUploadsOfOneNameRunAtTheSameTime() throws Exception {
		LoggedInUser user = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		UserPrincipal principal = new UserPrincipal(user.userId(), TenantId.SELF_HOST, "session-1",
				Set.of(Roles.MEMBER));
		String name = "Race Desk";
		CyclicBarrier start = new CyclicBarrier(2);
		Callable<List<UploadResult>> race = () -> {
			List<UploadResult> results = new ArrayList<>();
			start.await(RACE_TIMEOUT_SECONDS, TimeUnit.SECONDS);
			tenantRunner.run(TenantId.SELF_HOST,
					() -> results.addAll(invokers.upload(principal, raceFiles(name), false)));
			return results;
		};
		List<UploadResult> results = new ArrayList<>();
		ExecutorService threads = Executors.newFixedThreadPool(2);
		try {
			Future<List<UploadResult>> first = threads.submit(race);
			Future<List<UploadResult>> second = threads.submit(race);
			results.addAll(first.get(RACE_TIMEOUT_SECONDS, TimeUnit.SECONDS));
			results.addAll(second.get(RACE_TIMEOUT_SECONDS, TimeUnit.SECONDS));
		}
		finally {
			threads.shutdownNow();
		}

		assertThat(results).as("the results of the 2 uploads").hasSize(2 * FILES_OF_A_RACE)
			.allSatisfy(result -> assertThat(result).isInstanceOf(UploadResult.Created.class));
		List<UploadResult.Created> created = results.stream().map(UploadResult.Created.class::cast).toList();
		assertThat(created.stream().map(result -> result.name().toLowerCase(Locale.ROOT)).toList())
			.as("the invoker names")
			.doesNotHaveDuplicates();
		Set<String> expected = new HashSet<>();
		expected.add(name);
		for (int number = 2; number <= 2 * FILES_OF_A_RACE; number++) {
			expected.add(name + "_" + number);
		}
		assertThat(storedNamesOf(user)).as("the stored invoker names of the owner")
			.containsExactlyInAnyOrderElementsOf(expected);
		assertThat(created).as("the results without a warning").filteredOn(result -> result.warnings().isEmpty())
			.singleElement()
			.satisfies(result -> assertThat(result.name()).as("the name without a number").isEqualTo(name));
	}

	/**
	 * The marker is in the invoker name, so it is in each lookup of a name in use, in lower case, and in the change of
	 * the replace with all parts of the file. The check is not case-sensitive for this reason.
	 */
	@Test
	@ExtendWith(OutputCaptureExtension.class)
	void uploadWritesNoInvokerNameToTheLogWhenCoreNumbersAndReplacesWithTheDataAccessLogAtDebug(CapturedOutput output) {
		LoggedInUser user = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String name = "Desk " + InvokerFiles.marker();

		List<MvcTestResult> uploads = atDebug(() -> List.of(upload(user, file("desk.xml", name)),
				upload(user, file("desk-copy.xml", name)), replace(user, file("desk-v2.xml", name))));

		assertThat(JsonPath.<String>read(LoginRequests.bodyOf(uploads.get(1)), "$[0].name"))
			.as("the name of the second upload").isEqualTo(name + "_2");
		assertThat(JsonPath.<String>read(LoginRequests.bodyOf(uploads.get(2)), "$[0].result"))
			.as("the result of the replace").isEqualTo("replaced");
		assertThat(output.getAll()).as("the log").doesNotContainIgnoringCase(name.substring("Desk ".length()));
	}

	@Test
	void startupCreatesAUniqueIndexOnTheTenantTheOwnerAndTheNameKey() {
		List<IndexInfo> indexes = mongo.indexOps(COLLECTION).getIndexInfo();

		assertThat(indexes).as("the indexes of the collection %s", COLLECTION)
			.filteredOn(index -> NAME_INDEX.equals(index.getName()))
			.singleElement()
			.satisfies(index -> {
				assertThat(index.isUnique()).as("unique").isTrue();
				assertThat(index.getIndexFields()).extracting(IndexField::getKey)
					.containsExactly("tenantId", "owner", "nameKey");
			});
	}

	private MvcTestResult upload(LoggedInUser user, MockPart... files) {
		MvcTestResult upload = InvokerRequests.upload(mvc, user.sessionJwt(), files);
		assertThat(upload).as("the upload").hasStatusOk();
		return upload;
	}

	private MvcTestResult replace(LoggedInUser user, MockPart... files) {
		MvcTestResult replace = InvokerRequests.uploadWithReplace(mvc, user.sessionJwt(), files);
		assertThat(replace).as("the upload with replace").hasStatusOk();
		return replace;
	}

	/**
	 * Runs the step with the loggers of {@link #DEBUG_LOGGERS} at the level DEBUG, and sets the levels of before again
	 * after the step.
	 */
	private static <T> T atDebug(Supplier<T> step) {
		LoggingSystem logging = LoggingSystem.get(InvokerReplaceIntegrationTest.class.getClassLoader());
		Map<String, LogLevel> configured = new LinkedHashMap<>();
		DEBUG_LOGGERS.forEach(logger -> configured.put(logger,
				logging.getLoggerConfiguration(logger).getConfiguredLevel()));
		try {
			DEBUG_LOGGERS.forEach(logger -> logging.setLogLevel(logger, LogLevel.DEBUG));
			DEBUG_LOGGERS.forEach(logger -> assertThat(logging.getLoggerConfiguration(logger).getEffectiveLevel())
				.as("the level of the log %s", logger).isEqualTo(LogLevel.DEBUG));
			return step.get();
		}
		finally {
			configured.forEach(logging::setLogLevel);
		}
	}

	private Document stored(String key) {
		Document stored = mongo.getCollection(COLLECTION).find(new Document("_id", key)).first();
		assertThat(stored).as("the document of the invoker key %s", key).isNotNull();
		return stored;
	}

	private long keptInvokersOf(LoggedInUser user) {
		return mongo.getCollection(COLLECTION).countDocuments(new Document("owner", user.userId()));
	}

	private List<String> storedNamesOf(LoggedInUser user) {
		List<String> names = new ArrayList<>();
		mongo.getCollection(COLLECTION).find(new Document("owner", user.userId()))
			.forEach(stored -> names.add(stored.getString("name")));
		return names;
	}

	private static long revisionOf(Document stored) {
		assertThat(stored.get("revision")).as("the revision").isInstanceOf(Number.class);
		return ((Number) stored.get("revision")).longValue();
	}

	/** The files of 1 upload of the race, each with the invoker name. */
	private static List<InvokerFile> raceFiles(String name) {
		byte[] content = xmlNamed(name).getBytes(StandardCharsets.UTF_8);
		return IntStream.rangeClosed(1, FILES_OF_A_RACE)
			.mapToObj(number -> new InvokerFile("race-" + number + ".xml", content))
			.toList();
	}

	/** An XML file of an upload: the example file with the invoker name. */
	private static MockPart file(String fileName, String invokerName) {
		return InvokerRequests.xmlFile(fileName, xmlNamed(invokerName));
	}

	private static String xmlNamed(String invokerName) {
		return InvokerFiles.example().replace("<name>" + DESK + "</name>", "<name>" + invokerName + "</name>");
	}

	/** The example file of the paging, which has other parts than the example file, with the invoker name. */
	private static String trackerNamed(String invokerName) {
		return InvokerFiles.paginationExample()
			.replace("<name>Example Issue Tracker</name>", "<name>" + invokerName + "</name>");
	}

	/** The JSON form of {@link #trackerNamed(String)}. */
	private static String trackerJsonFormNamed(String invokerName) {
		return InvokerFiles.paginationExampleJsonForm()
			.replace("\"name\": \"Example Issue Tracker\"", "\"name\": \"" + invokerName + "\"");
	}

}
