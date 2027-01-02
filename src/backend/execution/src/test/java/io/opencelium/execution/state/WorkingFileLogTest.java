package io.opencelium.execution.state;

import java.nio.file.Path;
import java.util.List;
import java.util.function.Function;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import io.opencelium.execution.testsupport.fake.DiskWithoutWrites;
import io.opencelium.execution.testsupport.fake.RecordedLog;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Timeout(60)
class WorkingFileLogTest {

	/// A write of some bytes also works on a nearly full disk, so it does not end the time without writes.
	@Test
	void theLogHas1LineForEachTimeWithoutWritesWhenSmallWritesWorkDuringIt(@TempDir Path dataDirectory,
			@TempDir Path backend) throws Exception {
		List<String> lines = RecordedLog.linesOf(WritesOnANearlyFullDisk.class, dataDirectory.toString(), backend);

		List<String> ofTheFile = lines.stream().filter(line -> line.contains(WorkingFile.class.getName())).toList();
		assertEquals(2, ofTheFile.size(), () -> "the lines of the 2 times without writes: " + ofTheFile);
		assertTrue(ofTheFile.stream().allMatch(line -> line.startsWith("ERROR ") && line.contains("SQLITE_")),
				() -> "the cause in each line: " + ofTheFile);
	}

	/// Only the question if the engine can write ends a time without writes. It is public, because the test makes it by its name.
	public static final class WritesOnANearlyFullDisk implements Function<String, List<String>> {

		private static final int LARGEST_FILE = 400_000;

		private static final byte[] SMALL = new byte[100];

		private static final byte[] LARGE = new byte[2 * LARGEST_FILE];

		@Override
		public List<String> apply(String dataDirectory) {
			try (WorkingFile file = WorkingFile.open(Path.of(dataDirectory), Thread.ofPlatform().daemon().factory());
					DiskWithoutWrites _ = DiskWithoutWrites.refuseFilesAbove(LARGEST_FILE)) {
				for (int number = 0; number < 3; number++) {
					assertThrows(WorkingFileException.class, () -> file.saveRun("large", "acme", LARGE));
					file.saveRun("small" + number, "acme", SMALL);
				}
				assertTrue(file.canWrite(), "a small write works, and the disk has free space");
				assertThrows(WorkingFileException.class, () -> file.saveRun("large", "acme", LARGE));
			}
			return RecordedLog.lines();
		}

	}

}
