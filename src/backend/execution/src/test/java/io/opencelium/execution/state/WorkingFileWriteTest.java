package io.opencelium.execution.state;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import io.opencelium.execution.testsupport.fixture.DataDirectoryFiles;
import io.opencelium.execution.testsupport.fixture.RunningCall;
import io.opencelium.execution.testsupport.fixture.WorkingFileCopy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// 1 thread writes for all runs. The test makes this thread, so it can hold it before its first write.
@Timeout(60)
class WorkingFileWriteTest {

	private static final byte[] JOB_MESSAGE = { 1, 2, 3 };

	private final CountDownLatch mayWrite = new CountDownLatch(1);

	private final ThreadFactory held = work -> Thread.ofPlatform().daemon().unstarted(() -> {
		awaitTheTest();
		work.run();
	});

	@TempDir
	private Path dataDirectory;

	@TempDir
	private Path copies;

	@Test
	void saveRunWaitsForTheWriteWhenTheThreadThatWritesDidNoWorkYet() throws Exception {
		try (WorkingFile file = WorkingFile.open(dataDirectory, held)) {
			RunningCall<Object> save = RunningCall.start(saveOf(file, "waiting0"));
			assertTrue(save.staysOpenFor(Duration.ofMillis(300)), "the call waits for the write");
			assertFalse(DataDirectoryFiles.hold(dataDirectory, "waiting0"), "the run before the write");

			mayWrite.countDown();
			save.result();

			assertTrue(DataDirectoryFiles.hold(dataDirectory, "waiting0"), "the run after the write");
		}
		finally {
			mayWrite.countDown();
		}
	}

	/// 10 writes need 10 times the time of the disk.
	@Test
	void saveRunMakes1WriteFor10RunsWhenAllOfThemWait() throws Exception {
		try (WorkingFile file = WorkingFile.open(dataDirectory, held)) {
			int before = WorkingFileCopy.of(dataDirectory, copies).writes();
			List<RunningCall<Object>> saves = IntStream.range(0, 10)
				.mapToObj(number -> RunningCall.start(saveOf(file, "waiting" + number)).untilItWaits())
				.toList();

			mayWrite.countDown();
			for (RunningCall<Object> save : saves) {
				save.result();
			}

			WorkingFileCopy after = WorkingFileCopy.of(dataDirectory, copies);
			assertEquals(1, after.writes() - before, "the writes for the 10 runs");
			assertEquals(10, after.rows().stream().filter(row -> row.contains("acme")).count(), "the saved runs");
		}
		finally {
			mayWrite.countDown();
		}
	}

	@Test
	void saveRunAndDeleteRunLeaveExactlyTheOpenRunsWhen20ThreadsWriteAtTheSameTime() throws Exception {
		mayWrite.countDown();
		try (WorkingFile file = WorkingFile.open(dataDirectory, held)) {
			List<RunningCall<Object>> threads = IntStream.range(0, 20)
				.mapToObj(thread -> RunningCall.start(Executors.callable(() -> {
					for (int number = 0; number < 20; number++) {
						file.saveRun("t" + thread + "r" + number, "acme", JOB_MESSAGE);
						if (number % 2 == 0) {
							file.deleteRun("t" + thread + "r" + number);
						}
					}
				})))
				.toList();
			for (RunningCall<Object> thread : threads) {
				thread.result();
			}

			List<List<Object>> rows = WorkingFileCopy.of(dataDirectory, copies).rows();
			assertEquals(200, rows.stream().filter(row -> row.contains("acme")).count(), "the open runs");
			assertEquals(1, rows.stream().filter(row -> row.contains("t7r19")).count(), "a run that is open");
			assertEquals(0, rows.stream().filter(row -> row.contains("t7r18")).count(), "a run that is deleted");
		}
	}

	@Test
	void saveRunEndsWithTheRunOnTheDiskOrWithAFailureWhenTheFileClosesDuringItsWait() throws Exception {
		WorkingFile file = WorkingFile.open(dataDirectory, held);
		try {
			RunningCall<Object> save = RunningCall.start(saveOf(file, "waiting0")).untilItWaits();
			RunningCall<Object> close = RunningCall.start(Executors.callable(file::close)).untilItWaitsOrEnds();
			mayWrite.countDown();

			close.result();
			assertTrue(save.endsInTime(), "the call that waited ends");
			try {
				save.result();
				assertTrue(DataDirectoryFiles.hold(dataDirectory, "waiting0"), "the run of a call without a failure");
			}
			catch (ExecutionException failed) {
				assertEquals(WorkingFileException.class, failed.getCause().getClass(), "the failure of the call");
			}
		}
		finally {
			mayWrite.countDown();
		}
	}

	private static Callable<Object> saveOf(WorkingFile file, String run) {
		return Executors.callable(() -> file.saveRun(run, "acme", JOB_MESSAGE));
	}

	private void awaitTheTest() {
		try {
			mayWrite.await();
		}
		catch (InterruptedException interrupted) {
			// The close can interrupt the thread. Its work must then see this and not the test.
			Thread.currentThread().interrupt();
		}
	}

}
