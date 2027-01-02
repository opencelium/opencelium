package io.opencelium.execution.state;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.lang.reflect.RecordComponent;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ThreadFactory;
import java.util.stream.Stream;

import org.junit.jupiter.api.Named;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.common.transport.CurrentRounds;
import io.opencelium.common.transport.IfBranch;
import io.opencelium.common.transport.NodeEndReport;
import io.opencelium.common.transport.NodeEndState;
import io.opencelium.common.transport.RequestCounts;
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

	/// When a test of this file is red, the format number must change. To make the file for a new number, save the values of
	/// these tests through a [WorkingFile], close it, and put its `runs.db` here with the new number in the name.
	private static final String EXAMPLE = "working-file-format-1.db";

	private static final List<Round> ROUND_0 = List.of(new Round("loop_1", 0));

	private static final List<Round> ROUND_1 = List.of(new Round("loop_1", 1));

	private static final List<Round> ROUND_2 = List.of(new Round("loop_1", 2));

	private static final List<Round> ROUND_0_OF_THE_INNER_LOOP = List.of(new Round("loop_1", 0), new Round("loop_2", 0));

	private static final List<Round> ROUND_1_OF_THE_INNER_LOOP = List.of(new Round("loop_1", 0), new Round("loop_2", 1));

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

	/// The file has 1 counted crash and the mark of a second one.
	@Test
	void openKeepsTheRunWithItsCountsAndItsEndedRoundsWhenTheFileIsTheStoredExample() {
		try (WorkingFile file = openACopyOfTheExample()) {
			assertEquals(List.of(new StoredRun(RUN, "acme", 3, 2, at("02:01:09"))), file.savedRuns());
			SavedState state = file.stateOf(RUN);
			assertArrayEquals(bytesOf("job message"), state.jobMessage());
			assertEquals(at("02:00:00"), state.startedAt());
			assertEquals(3, state.restarts());
			assertEquals(Duration.ofMillis(95_500), state.usedRunTime());
			assertEquals(Set.of(ROUND_1, ROUND_0_OF_THE_INNER_LOOP), state.endedRounds());
			assertEquals(9, state.steps().size());
		}
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("stepsOfTheExample")
	void openKeepsEachFieldOfTheStepWhenTheFileIsTheStoredExample(SavedStep expected) {
		try (WorkingFile file = openACopyOfTheExample()) {
			SavedStep step = file.stateOf(RUN).steps().get((int) expected.number() - 1);

			assertEquals(textOf(expected), textOf(step));
		}
	}

	static Stream<Named<SavedStep>> stepsOfTheExample() {
		return Stream.of(
				Named.of("a finished node with a value", new SavedStep(1, "getTickets_1", List.of(), at("02:00:01"), null,
						false, new SavedProgress(null, null, 0, 0, false, null, withoutATry(0)),
						new SavedEnd(new NodeEndReport(RUN, "getTickets_1", NodeEndState.DONE, 200, null,
								CurrentRounds.NONE, 0, null), at("02:01:01"), false, null),
						List.of(new SavedValue(List.of(), bytesOf("value of getTickets_1"))))),
				Named.of("an open LOOP with its list", new SavedStep(2, "loop_1", List.of(), at("02:00:02"), 3, false,
						new SavedProgress(null, null, 0, 0, false, null, withoutATry(0)), null,
						List.of(new SavedValue(List.of(), bytesOf("list of loop_1"))))),
				Named.of("an IF with the branch then", new SavedStep(3, "if_1", ROUND_0, at("02:00:03"), null, false,
						new SavedProgress(null, null, 0, 0, false, null, withoutATry(0)),
						new SavedEnd(new NodeEndReport(RUN, "if_1", NodeEndState.DONE, null, IfBranch.THEN,
								new CurrentRounds("loop_1", List.of(0)), 0, null), at("02:01:03"), false, null),
						List.of())),
				Named.of("an IF with the branch else", new SavedStep(4, "if_1", ROUND_1, at("02:00:04"), null, false,
						new SavedProgress(null, null, 0, 0, false, null, withoutATry(0)),
						new SavedEnd(new NodeEndReport(RUN, "if_1", NodeEndState.DONE, null, IfBranch.ELSE,
								new CurrentRounds("loop_1", List.of(1)), 0, null), at("02:01:04"), false, null),
						List.of())),
				Named.of("a failed node with accepted errors", new SavedStep(5, "createCI_1", ROUND_0, at("02:00:05"),
						null, false, new SavedProgress(null, null, 0, 0, false, null, withoutATry(2)),
						new SavedEnd(new NodeEndReport(RUN, "createCI_1", NodeEndState.FAILED, 422, null,
								new CurrentRounds("loop_1", List.of(0)), 2, null), at("02:01:05"), true,
								bytesOf("errors of createCI_1")),
						List.of())),
				Named.of("a finished divided list in a nested LOOP", new SavedStep(6, "sendParts_1",
						ROUND_1_OF_THE_INNER_LOOP, at("02:00:06"), null, false,
						new SavedProgress(null, 6, 4, 2, false, null, withoutATry(3)),
						new SavedEnd(new NodeEndReport(RUN, "sendParts_1", NodeEndState.DONE, null, null,
								new CurrentRounds("loop_1", List.of(0, 1)), 3, new RequestCounts(6, 4, 2)),
								at("02:01:06"), false, null),
						List.of(new SavedValue(ROUND_1_OF_THE_INNER_LOOP, bytesOf("value of sendParts_1"))))),
				Named.of("an open node in the wait for its next try", new SavedStep(7, "updateTicket_1", ROUND_2,
						at("02:00:07"), null, false,
						new SavedProgress(bytesOf("calculated values of updateTicket_1"), null, 0, 0, false, null,
								new SavedTries(2, 4, at("02:05:00"), Duration.ofSeconds(30),
										bytesOf("last error of updateTicket_1"), 503)),
						null, List.of())),
				Named.of("an open request of a divided list", new SavedStep(8, "notify_1", ROUND_2, at("02:00:08"), null,
						true,
						new SavedProgress(bytesOf("calculated values of notify_1"), 7, 3, 1, true,
								bytesOf("errors of notify_1"), withoutATry(5)),
						null, List.of(new SavedValue(ROUND_2, bytesOf("value of notify_1"))))),
				Named.of("a stopped node with calculated values", new SavedStep(9, "sendReport_1", List.of(),
						at("02:00:09"), null, false,
						new SavedProgress(bytesOf("calculated values of sendReport_1"), null, 0, 0, false, null,
								withoutATry(0)),
						new SavedEnd(new NodeEndReport(RUN, "sendReport_1", NodeEndState.STOPPED, null, null,
								CurrentRounds.NONE, 0, null), at("02:01:09"), false, null),
						List.of())));
	}

	private static SavedTries withoutATry(int repeats) {
		return new SavedTries(0, repeats, null, null, null, null);
	}

	/// 2 records are not equal when they have bytes, also with the same content. This text has the content.
	private static String textOf(Object value) {
		return switch (value) {
			case null -> "null";
			case byte[] bytes -> new String(bytes, StandardCharsets.UTF_8);
			case List<?> list -> list.stream().map(WorkingFileFormatTest::textOf).toList().toString();
			case Record record -> Arrays.stream(record.getClass().getRecordComponents())
				.map(component -> component.getName() + "=" + textOf(valueOf(component, record)))
				.toList()
				.toString();
			default -> value.toString();
		};
	}

	private static Object valueOf(RecordComponent component, Record record) {
		try {
			return component.getAccessor().invoke(record);
		}
		catch (ReflectiveOperationException ex) {
			throw new IllegalStateException(ex);
		}
	}

	private static byte[] bytesOf(String text) {
		return text.getBytes(StandardCharsets.UTF_8);
	}

	private static Instant at(String time) {
		return Instant.parse("2030-01-02T" + time + "Z");
	}

	private WorkingFile openACopyOfTheExample() {
		WorkingFile.open(dataDirectory, THREADS).close();
		byte[] example = bytesOfTheExample();
		return WorkingFile.open(copy().withTheBytes(_ -> example).directory(), THREADS);
	}

	private static byte[] bytesOfTheExample() {
		try (InputStream example = WorkingFileFormatTest.class.getResourceAsStream(EXAMPLE)) {
			return example.readAllBytes();
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}

	private WorkingFileCopy copy() {
		return WorkingFileCopy.of(dataDirectory, copies);
	}

}
