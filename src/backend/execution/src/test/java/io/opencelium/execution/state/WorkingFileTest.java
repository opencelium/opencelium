package io.opencelium.execution.state;

import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ThreadFactory;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import io.opencelium.execution.testsupport.fixture.DataDirectoryFiles;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// A delete of SQLite can leave the bytes on the disk, so the tests search the bytes of all files and not the rows.
@Timeout(60)
class WorkingFileTest {

	private static final ThreadFactory THREADS = Thread.ofPlatform().daemon().factory();

	private static final String RUN = "4f9a0c27d1b84e6fa35c70d21e98b6f3";

	private static final String OTHER_RUN = "5a0b1d38e2c95f70b46d81e32fa9c704";

	private final byte[] jobMessage = randomBytes();

	private final byte[] otherJobMessage = randomBytes();

	@TempDir
	private Path dataDirectory;

	@TempDir
	private Path otherDirectory;

	@Test
	void openFailsWithTheDirectoryAndDeletesNoRunWhenAnotherOneHasTheFileOpen() {
		try (WorkingFile first = WorkingFile.open(dataDirectory, THREADS)) {
			first.saveRun(RUN, "acme", jobMessage);

			WorkingFileException refused = assertThrows(WorkingFileException.class,
					() -> WorkingFile.open(dataDirectory, THREADS).close());

			assertTrue(refused.getMessage().contains(dataDirectory.toString()), refused.getMessage());
			first.saveRun(OTHER_RUN, "globex", otherJobMessage);
			assertTrue(holds(RUN), "the run from before the second opener");
			assertTrue(holds(OTHER_RUN), "the run after the second opener");
		}
	}

	@Test
	void openWorksWhenTheEarlierOneIsClosed() {
		WorkingFile.open(dataDirectory, THREADS).close();

		try (WorkingFile next = WorkingFile.open(dataDirectory, THREADS)) {
			next.saveRun(RUN, "acme", jobMessage);

			assertTrue(holds(RUN), "the run of the next process");
		}
	}

	/// A crash leaves the files as they are at this moment.
	@Test
	void openKeepsTheDataOfTheRunsWhenAnEarlierProcessCrashed() {
		try (WorkingFile crashed = WorkingFile.open(dataDirectory, THREADS)) {
			crashed.saveRun(RUN, "acme", jobMessage);
			DataDirectoryFiles.copy(dataDirectory, otherDirectory);
		}

		try (WorkingFile _ = WorkingFile.open(otherDirectory, THREADS)) {
			assertHoldsTheRun(otherDirectory, RUN, jobMessage);
		}
	}

	@Test
	void openKeepsTheDataOfTheRunsWhenAnEarlierProcessClosedTheFile() {
		try (WorkingFile earlier = WorkingFile.open(dataDirectory, THREADS)) {
			earlier.saveRun(RUN, "acme", jobMessage);
		}

		try (WorkingFile _ = WorkingFile.open(dataDirectory, THREADS)) {
			assertHoldsTheRun(dataDirectory, RUN, jobMessage);
		}
	}

	@Test
	void stateOfGivesTheUsedRunTimeOnlyForTheRunWithOneWhenAnEarlierProcessSavedIt() {
		try (WorkingFile earlier = WorkingFile.open(dataDirectory, THREADS)) {
			earlier.saveRun(RUN, "acme", jobMessage);
			earlier.saveRun(OTHER_RUN, "globex", otherJobMessage);
			earlier.saveUsedRunTime(RUN, Duration.ofSeconds(30));
			earlier.saveUsedRunTime(RUN, Duration.ofMinutes(50));
		}

		try (WorkingFile next = WorkingFile.open(dataDirectory, THREADS)) {
			assertEquals(Duration.ofMinutes(50), next.stateOf(RUN).usedRunTime(), "the run with a used run time");
			assertEquals(Duration.ZERO, next.stateOf(OTHER_RUN).usedRunTime(), "the other run");
		}
	}

	@Test
	void deleteRunLeavesNoByteOfTheRunWhenAnEarlierProcessSavedIt() {
		try (WorkingFile earlier = WorkingFile.open(dataDirectory, THREADS)) {
			earlier.saveRun(RUN, "acme", jobMessage);
			earlier.saveRun(OTHER_RUN, "globex", otherJobMessage);
		}

		try (WorkingFile next = WorkingFile.open(dataDirectory, THREADS)) {
			next.deleteRun(RUN);

			assertHoldsNothingOf(dataDirectory, RUN, jobMessage);
			assertHoldsTheRun(dataDirectory, OTHER_RUN, otherJobMessage);
		}
	}

	@Test
	void saveRunWritesTheRunIdAndTheTenantIdAndTheBytesOfTheJobMessageWhenTheRunIsNew() {
		try (WorkingFile file = WorkingFile.open(dataDirectory, THREADS)) {
			file.saveRun(RUN, "acme-tenant", jobMessage);

			assertTrue(holds(RUN), "the run ID");
			assertTrue(holds("acme-tenant"), "the tenant ID");
			assertHoldsTheJobMessage(jobMessage);
		}
	}

	@Test
	void deleteRunLeavesNoByteOfTheRunAndKeepsTheOtherRunWhenTheFileHas2Runs() {
		try (WorkingFile file = WorkingFile.open(dataDirectory, THREADS)) {
			file.saveRun(RUN, "acme", jobMessage);
			file.saveRun(OTHER_RUN, "globex", otherJobMessage);

			file.deleteRun(RUN);

			assertHoldsNothingOf(dataDirectory, RUN, jobMessage);
			assertTrue(holds(OTHER_RUN), "the run ID of the other run");
			assertHoldsTheJobMessage(otherJobMessage);
		}
	}

	@Test
	void deleteRunChangesNothingWhenTheFileDoesNotHaveTheRun() {
		try (WorkingFile file = WorkingFile.open(dataDirectory, THREADS)) {
			file.saveRun(OTHER_RUN, "globex", otherJobMessage);

			file.deleteRun(RUN);

			assertTrue(holds(OTHER_RUN), "the other run");
		}
	}

	/// A run can still write while the application closes its parts, and it must not wait for all time.
	@Test
	void saveRunFailsWhenTheFileIsClosed() {
		WorkingFile file = WorkingFile.open(dataDirectory, THREADS);
		file.close();

		assertThrows(WorkingFileException.class, () -> file.saveRun(RUN, "acme", jobMessage));
	}

	@Test
	void closeEndsTheThreadThatWritesWhenTheFileIsOpen() throws Exception {
		List<Thread> made = new CopyOnWriteArrayList<>();
		WorkingFile file = WorkingFile.open(dataDirectory, work -> {
			Thread thread = THREADS.newThread(work);
			made.add(thread);
			return thread;
		});
		file.saveRun(RUN, "acme", jobMessage);

		file.close();

		assertEquals(1, made.size(), "the threads that write");
		assertTrue(made.getFirst().join(Duration.ofSeconds(10)), "the thread ends");
	}

	private boolean holds(String text) {
		return DataDirectoryFiles.hold(dataDirectory, text);
	}

	private void assertHoldsTheJobMessage(byte[] bytes) {
		assertHoldsTheJobMessage(dataDirectory, bytes);
	}

	/// The job message has 625 parts, and only some of them can be at the end of a page.
	private static void assertHoldsTheJobMessage(Path directory, byte[] bytes) {
		assertTrue(DataDirectoryFiles.partsIn(directory, bytes) > 600, "the bytes of the job message");
	}

	private static void assertHoldsTheRun(Path directory, String run, byte[] jobMessage) {
		assertTrue(DataDirectoryFiles.hold(directory, run), "the run ID");
		assertHoldsTheJobMessage(directory, jobMessage);
	}

	private static void assertHoldsNothingOf(Path directory, String run, byte[] jobMessage) {
		assertFalse(DataDirectoryFiles.hold(directory, run), "the run ID");
		assertEquals(0, DataDirectoryFiles.partsIn(directory, jobMessage), "the parts of the job message in the files");
	}

	/// More than 1 page of SQLite, which has 4096 bytes.
	private static byte[] randomBytes() {
		byte[] bytes = new byte[10_000];
		new SecureRandom().nextBytes(bytes);
		return bytes;
	}

}
