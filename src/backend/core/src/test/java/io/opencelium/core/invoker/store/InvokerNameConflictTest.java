package io.opencelium.core.invoker.store;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;

import io.opencelium.common.secret.SecretReference;
import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.authz.ResourceAccess;
import io.opencelium.core.icon.SubjectIconService;
import io.opencelium.core.invoker.check.InvokerCheckRun;
import io.opencelium.core.invoker.model.InvokerConfig;
import io.opencelium.core.invoker.shared.InvokerError;
import io.opencelium.core.invoker.shared.UploadRefusedException;
import io.opencelium.core.invoker.upload.InvokerFile;
import io.opencelium.core.settings.SettingReader;
import io.opencelium.core.testsupport.fixture.InvokerFiles;
import io.opencelium.core.user.UsernameLookup;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.mockito.Mockito.mock;

/**
 * The database refuses a second invoker with 1 name key of 1 owner with a duplicate-key error, also when another upload
 * kept the name a moment before. A refused name is in use, so the file goes on with the next number and never looks up
 * a name again that it found in use. No number of refused names stops the upload.
 * <p>
 * A replace that meets another replace of the same invoker reads the invoker again and tries again with the next
 * revision. After 10 such tries for 1 file, the upload stops with the error {@code invoker-name-conflict}, status 409,
 * and gives no upload result. The invokers of the files before that file stay. When the database refuses the name of a
 * file that permits a replace, the next try finds the invoker of the other upload and replaces it. The refused name is
 * none of the 10 tries.
 * <p>
 * A fake repository plays the other uploads: each insert of a name of the file in the race meets a duplicate-key
 * error, for a given number of tries. With the error, the fake stores the invoker of the other upload with that name
 * key, so that each lookup sees the name key as in use, as the database does. A replace of the fake can meet another
 * replace first, which raises the stored revision by 1.
 */
class InvokerNameConflictTest {

	/** The number of lost replaces of 1 file that stops an upload. */
	private static final int REPLACE_TRIES = 10;

	/** More refused names of 1 file than the lost replaces that stop an upload. */
	private static final int MANY_REFUSED_NAMES = 25;

	private static final String RACE_NAME = "Conflict Desk";

	private static final String RACE_KEY = "conflict desk";

	private static final UserPrincipal OWNER = new UserPrincipal("owner-1", TenantId.SELF_HOST, "session-1", Set.of());

	/**
	 * The other uploads write each name that the file tries first: the plain name, then the names with the numbers 2 to
	 * 25. The next try takes the lowest free name, the name with the number 26.
	 */
	@Test
	void uploadKeepsTheFileWithTheNextNumberWhenOtherUploadsTakeManyNamesFirst() {
		RaceRepository invokers = new RaceRepository(MANY_REFUSED_NAMES, 0);
		InvokerService service = serviceWith(invokers);
		List<InvokerFile> files = List.of(file("desk.xml", "Example Desk"), file("conflict.xml", RACE_NAME));

		List<UploadResult> results = service.upload(OWNER, files, false);

		String name = RACE_NAME + "_26";
		assertThat(results).as("the upload result").hasSize(2);
		assertThat(results.get(1)).as("the result of the file in the race").isInstanceOfSatisfying(
				UploadResult.Created.class,
				created -> assertThat(created.name()).as("the invoker name").isEqualTo(name));
		assertThat(invokers.raceTries()).as("the insert tries of the file in the race")
			.isEqualTo(MANY_REFUSED_NAMES + 1);
		assertThat(invokers.keptNames()).as("the invokers that the upload kept").containsExactly("Example Desk", name);
	}

	/**
	 * A file that looks up its earlier names again after each refused name stays behind the upload that took the name,
	 * and loses the next name to it too.
	 */
	@Test
	void uploadLooksUpEachNameOnceWhenOtherUploadsTakeNamesOfTheFileFirst() {
		RaceRepository invokers = new RaceRepository(3, 0);
		InvokerService service = serviceWith(invokers);

		service.upload(OWNER, List.of(file("conflict.xml", RACE_NAME)), false);

		assertThat(invokers.lookedUpNameKeys()).as("the name keys that the upload looked up")
			.containsExactly(RACE_KEY, RACE_KEY + "_2", RACE_KEY + "_3", RACE_KEY + "_4");
	}

	/** The insert of the plain name meets the invoker of the other upload, which the file then replaces. */
	@Test
	void uploadWithReplaceReplacesTheInvokerOfAnotherUploadWhenThatUploadTakesTheNameFirst() {
		RaceRepository invokers = new RaceRepository(1, 0);
		InvokerService service = serviceWith(invokers);

		List<UploadResult> results = service.upload(OWNER, List.of(file("conflict.xml", RACE_NAME)), true);

		assertThat(results).as("the upload result").singleElement()
			.isInstanceOfSatisfying(UploadResult.Replaced.class,
					replaced -> assertThat(replaced.name()).as("the invoker name").isEqualTo(RACE_NAME));
		assertThat(invokers.raceTries()).as("the insert tries of the file").isEqualTo(1);
		assertThat(invokers.replaceCalls()).as("the replace calls").isEqualTo(1);
	}

	/**
	 * Another replace raises the stored revision from 1 to 2 between the read of the upload and its first replace, so
	 * the first replace finds no invoker at the revision that it read. The second replace reads revision 2 and writes
	 * revision 3.
	 */
	@Test
	void uploadWithReplaceReplacesTheInvokerAtTheNextRevisionWhenAnotherReplaceComesFirst() {
		RaceRepository invokers = new RaceRepository(0, 1);
		invokers.store(new InvokerDocument("key-1", TenantId.SELF_HOST.value(), OWNER.userId(), RACE_NAME, RACE_KEY, 1,
				List.of(), new org.bson.Document()));
		InvokerService service = serviceWith(invokers);

		List<UploadResult> results = service.upload(OWNER, List.of(file("conflict.xml", RACE_NAME)), true);

		assertThat(results).as("the upload result").singleElement()
			.isNotInstanceOf(UploadResult.Invalid.class);
		assertThat(invokers.replaceCalls()).as("the replace calls").isEqualTo(2);
		assertThat(invokers.raceTries()).as("the insert tries of the file").isZero();
		assertThat(invokers.findOfOwnerByNameKey(OWNER.userId(), RACE_KEY)).as("the stored invoker")
			.hasValueSatisfying(stored -> {
				assertThat(stored.id()).as("the invoker key").isEqualTo("key-1");
				assertThat(stored.revision()).as("the revision").isEqualTo(3L);
				assertThat(stored.name()).as("the invoker name").isEqualTo(RACE_NAME);
			});
	}

	/**
	 * Each replace meets another replace first, so no replace of the upload finds the revision that it read. The file
	 * before it has a free name.
	 */
	@Test
	void uploadWithReplaceThrowsInvokerNameConflictAndKeepsTheFileBeforeWhen10ReplacesMeetAnotherReplace() {
		RaceRepository invokers = new RaceRepository(0, Integer.MAX_VALUE);
		invokers.store(new InvokerDocument("key-1", TenantId.SELF_HOST.value(), OWNER.userId(), RACE_NAME, RACE_KEY, 1,
				List.of(), new org.bson.Document()));
		InvokerService service = serviceWith(invokers);
		List<InvokerFile> files = List.of(file("desk.xml", "Example Desk"), file("conflict.xml", RACE_NAME));

		UploadRefusedException refused = assertThatExceptionOfType(UploadRefusedException.class)
			.isThrownBy(() -> service.upload(OWNER, files, true))
			.actual();

		assertThat(refused.error()).as("the error of the upload").isEqualTo(InvokerError.INVOKER_NAME_CONFLICT);
		ResponseEntity<ProblemDetail> response = refused.error().response();
		assertThat(response.getStatusCode()).as("the status code").isEqualTo(HttpStatus.CONFLICT);
		assertThat(response.getBody()).as("the problem detail").isNotNull();
		assertThat(response.getBody().getProperties()).as("the fields of the problem detail")
			.containsEntry(InvokerError.CODE_FIELD, "invoker-name-conflict");
		assertThat(invokers.replaceCalls()).as("the replace calls").isEqualTo(REPLACE_TRIES);
		assertThat(invokers.raceTries()).as("the insert tries of the file").isZero();
		assertThat(invokers.keptNames()).as("the invokers that the upload kept").containsExactly("Example Desk");
	}

	/** The insert of the plain name is refused, and then each replace meets another replace first. */
	@Test
	void uploadWithReplaceStillTries10ReplacesWhenTheDatabaseRefusedTheNameFirst() {
		RaceRepository invokers = new RaceRepository(1, Integer.MAX_VALUE);
		InvokerService service = serviceWith(invokers);
		List<InvokerFile> files = List.of(file("conflict.xml", RACE_NAME));

		UploadRefusedException refused = assertThatExceptionOfType(UploadRefusedException.class)
			.isThrownBy(() -> service.upload(OWNER, files, true))
			.actual();

		assertThat(refused.error()).as("the error of the upload").isEqualTo(InvokerError.INVOKER_NAME_CONFLICT);
		assertThat(invokers.raceTries()).as("the insert tries of the file").isEqualTo(1);
		assertThat(invokers.replaceCalls()).as("the replace calls").isEqualTo(REPLACE_TRIES);
	}

	private static InvokerService serviceWith(InvokerRepository invokers) {
		return new InvokerService(InvokerCheckRun.checkService(new DefaultSizeLimit()), invokers,
				mock(UsernameLookup.class), mock(ResourceAccess.class), mock(SubjectIconService.class), List.of());
	}

	/** The example file with the invoker name. */
	private static InvokerFile file(String fileName, String invokerName) {
		String text = InvokerFiles.example().replace("<name>Example Desk</name>", "<name>" + invokerName + "</name>");
		return new InvokerFile(fileName, text.getBytes(StandardCharsets.UTF_8));
	}

	/** The setting of the size limit of 1 invoker file at its default, 10 MB. */
	private static final class DefaultSizeLimit implements SettingReader {

		private static final int MAX_SIZE_MB = 10;

		@Override
		public List<Map<String, Object>> items(String key) {
			throw new IllegalArgumentException("No list setting in this test: " + key);
		}

		@Override
		public int integer(String key) {
			if (!InvokerConfig.MAX_SIZE_MB.equals(key)) {
				throw new IllegalArgumentException("No integer setting in this test: " + key);
			}
			return MAX_SIZE_MB;
		}

		@Override
		public Optional<Integer> optionalInteger(String key) {
			throw new IllegalArgumentException("No setting without a default in this test: " + key);
		}

		@Override
		public boolean truthValue(String key) {
			throw new IllegalArgumentException("No setting with a truth value in this test: " + key);
		}

		@Override
		public Optional<String> text(String key) {
			throw new IllegalArgumentException("No text setting in this test: " + key);
		}

		@Override
		public Optional<String> host(String key) {
			throw new IllegalArgumentException("No host setting in this test: " + key);
		}

		@Override
		public Optional<SecretReference> secretReference(String key) {
			throw new IllegalArgumentException("No secret setting in this test: " + key);
		}

	}

	/**
	 * The invokers of 1 owner in memory. Each insert of a name key that starts with {@value #RACE_KEY} meets a
	 * duplicate-key error until the given number of tries is used, as if another upload kept that name just before:
	 * the fake then stores the invoker of the other upload, with the same owner and name and another invoker key. A
	 * second invoker with the name key of a stored invoker also meets a duplicate-key error, as the unique index gives
	 * it. The first replaces meet another replace, which raises the stored revision by 1 before the condition of the
	 * replace applies.
	 */
	private static final class RaceRepository extends InvokerRepository {

		private final int failingInserts;

		private final int racingReplaces;

		/** The stored invokers by their name key, in the order of the writes. */
		private final Map<String, InvokerDocument> stored = new LinkedHashMap<>();

		/** The invoker keys of the invokers that the upload under test kept with an insert. */
		private final Set<String> keptByUpload = new HashSet<>();

		/** The name keys that the upload under test looked up, in the order of the lookups. */
		private final List<String> lookedUpNameKeys = new ArrayList<>();

		private int raceTries;

		private int replaceCalls;

		/**
		 * @param failingInserts the number of insert tries of the race that meet a duplicate-key error
		 * @param racingReplaces the number of replace calls that meet another replace first
		 */
		RaceRepository(int failingInserts, int racingReplaces) {
			super(null, null);
			this.failingInserts = failingInserts;
			this.racingReplaces = racingReplaces;
		}

		/** Stores an invoker that the owner has before the upload. */
		void store(InvokerDocument invoker) {
			stored.put(invoker.nameKey(), invoker);
		}

		@Override
		void insert(InvokerDocument invoker) {
			if (invoker.nameKey().startsWith(RACE_KEY)) {
				raceTries++;
				if (raceTries <= failingInserts) {
					store(new InvokerDocument("other-" + raceTries, invoker.tenantId(), invoker.owner(), invoker.name(),
							invoker.nameKey(), 1, List.of(), new org.bson.Document()));
					throw new DuplicateKeyException("The name key is in use.");
				}
			}
			if (findOfOwnerByNameKey(invoker.owner(), invoker.nameKey()).isPresent()) {
				throw new DuplicateKeyException("The name key is in use.");
			}
			stored.put(invoker.nameKey(), invoker);
			keptByUpload.add(invoker.id());
		}

		@Override
		public boolean nameKeyInUse(String ownerId, String nameKey) {
			lookedUpNameKeys.add(nameKey);
			return findOfOwnerByNameKey(ownerId, nameKey).isPresent();
		}

		@Override
		Optional<InvokerDocument> findOfOwnerByNameKey(String ownerId, String nameKey) {
			return Optional.ofNullable(stored.get(nameKey)).filter(invoker -> invoker.owner().equals(ownerId));
		}

		private Optional<InvokerDocument> storedOfOwner(String key, String ownerId) {
			return stored.values().stream()
				.filter(invoker -> invoker.id().equals(key) && invoker.owner().equals(ownerId))
				.findFirst();
		}

		@Override
		boolean replace(InvokerDocument replacement) {
			replaceCalls++;
			if (replaceCalls <= racingReplaces) {
				storedOfOwner(replacement.id(), replacement.owner()).ifPresent(this::raiseRevision);
			}
			Optional<InvokerDocument> current = storedOfOwner(replacement.id(), replacement.owner())
				.filter(invoker -> invoker.revision() == replacement.revision() - 1);
			current.ifPresent(invoker -> {
				stored.remove(invoker.nameKey());
				stored.put(replacement.nameKey(), replacement);
			});
			return current.isPresent();
		}

		/** The replace of another upload: the same invoker at the next revision. */
		private void raiseRevision(InvokerDocument invoker) {
			stored.put(invoker.nameKey(), new InvokerDocument(invoker.id(), invoker.tenantId(), invoker.owner(),
					invoker.name(), invoker.nameKey(), invoker.revision() + 1, invoker.acl(), invoker.invoker()));
		}

		List<String> lookedUpNameKeys() {
			return lookedUpNameKeys;
		}

		int raceTries() {
			return raceTries;
		}

		int replaceCalls() {
			return replaceCalls;
		}

		/** The invoker names that the upload under test kept with an insert, in the order of the inserts. */
		List<String> keptNames() {
			return stored.values().stream()
				.filter(invoker -> keptByUpload.contains(invoker.id()))
				.map(InvokerDocument::name)
				.toList();
		}

	}

}
