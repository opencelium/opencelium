package io.opencelium.execution.state;

import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.ThreadFactory;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.execution.testsupport.fixture.DataDirectoryFiles;
import io.opencelium.execution.testsupport.fixture.WorkingFileCopy;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/// The engine cannot know what the data of another format number means, so it starts with an empty file. Core then finds the
/// runs of the earlier file in their run records.
@Timeout(60)
class WorkingFileFormatTest {

	private static final ThreadFactory THREADS = Thread.ofPlatform().daemon().factory();

	private static final String RUN = "4f9a0c27d1b84e6fa35c70d21e98b6f3";

	private static final String OTHER_RUN = "5a0b1d38e2c95f70b46d81e32fa9c704";

	private static final byte[] JOB_MESSAGE = { 1, 2, 3 };

	@TempDir
	private Path dataDirectory;

	@TempDir
	private Path copies;

	@Test
	void openGivesTheFileTheFormatNumber1WhenTheFileIsNew() {
		WorkingFile.open(dataDirectory, THREADS).close();

		assertEquals(1, copy().formatNumber());
	}

	/// A file of a build without a format number has the number 0.
	@ParameterizedTest(name = "format {0}")
	@ValueSource(ints = { 0, 2 })
	void openStartsWithAnEmptyFileAndKeepsTheNextRunWhenTheFileHasAnotherFormatNumber(int format) {
		try (WorkingFile earlier = WorkingFile.open(dataDirectory, THREADS)) {
			earlier.saveRun(RUN, "acme", JOB_MESSAGE);
		}
		Path files = copy().withTheFormatNumber(format).directory();

		try (WorkingFile next = WorkingFile.open(files, THREADS)) {
			assertEquals(List.of(), next.savedRuns(), "the saved runs of the other format");
			assertFalse(DataDirectoryFiles.hold(files, RUN), "the run ID of the other format in the files");
			next.saveRun(OTHER_RUN, "acme", JOB_MESSAGE);
		}

		try (WorkingFile last = WorkingFile.open(files, THREADS)) {
			assertEquals(List.of(OTHER_RUN), last.savedRuns().stream().map(StoredRun::id).toList());
		}
	}

	/// This build had no column for the calculated values, so each later save of them failed.
	@Test
	void saveCalculatedKeepsTheValuesWhenABuildWithoutAFormatNumberMadeTheFile() {
		WorkingFile.open(dataDirectory, THREADS).close();
		Path files = copy().changedWith("ALTER TABLE step DROP COLUMN calculated").withTheFormatNumber(0).directory();
		byte[] calculated = { 4, 5, 6 };

		try (WorkingFile next = WorkingFile.open(files, THREADS)) {
			next.saveRun(RUN, "acme", JOB_MESSAGE);
			next.saveStart(RUN, 1, "createCI_1", List.of(), Instant.parse("2030-01-02T02:00:00Z"));
			next.saveCalculated(RUN, 1, calculated, null);

			assertArrayEquals(calculated, next.stateOf(RUN).steps().getFirst().progress().calculated());
		}
	}

	private WorkingFileCopy copy() {
		return WorkingFileCopy.of(dataDirectory, copies);
	}

}
