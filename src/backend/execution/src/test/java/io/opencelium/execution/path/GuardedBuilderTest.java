package io.opencelium.execution.path;

import java.util.List;
import java.util.function.LongSupplier;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static io.opencelium.execution.testsupport.fixture.ResponseFixture.json;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A text never allocates more memory than the limit of its evaluation, also when a late character is the first one that
 * needs 2 bytes. The JVM then copies the full text into a buffer with 2 bytes for each character. The tests use the real
 * memory of the thread.
 * <p>
 * The 2 writers of JSON texts give their parts to the builder. In a text of 450,000 characters, the part with the last
 * character has space in the buffer of approximately 513,000 characters. In a text of 515,000 characters it has no space, so
 * the buffer also grows. Without that last character, each of the 2 texts would be in its limit until there.
 */
class GuardedBuilderTest {

	private static final LongSupplier ALLOCATED_BYTES = EvaluationThreads.memoryOfCurrentThread();

	/** A limit that no text comes to. */
	private static final long NO_LIMIT = Long.MAX_VALUE / 2;

	private static final int PARTS = 40;

	/** Keeps the compiler from the removal of the copy. */
	private volatile String kept;

	/**
	 * Each limit is 8 bytes above the one before it, to the memory of the full text. So when the calculated memory of a step
	 * is less than the real one, the text allocates more than one of these limits. A text has the parts 0 to 39, so with part
	 * 40 it has no character that needs 2 bytes.
	 */
	@ParameterizedTest(name = "parts of {0} characters, the first with 2 bytes for a character is part {1}")
	@CsvSource({ "10, 0", "10, 1", "10, 5", "10, 39", "10, 40", "100, 0", "100, 1", "100, 5", "100, 39", "100, 40" })
	void appendAndCompleteAllocateNoMoreThanEachLimitWhenAPartNeeds2BytesForEachCharacter(int length, int partWith2Bytes) {
		// The first text loads the classes, which also needs memory of the thread.
		allocatedByAText(length, partWith2Bytes, NO_LIMIT);
		long fullText = allocatedByAText(length, partWith2Bytes, NO_LIMIT);

		for (long limit = 200; limit <= fullText + 200; limit += 8) {
			assertIsInTheLimit(allocatedByAText(length, partWith2Bytes, limit), limit);
		}
	}

	@ParameterizedTest(name = "{0} characters, a limit of {1} bytes")
	@CsvSource({ "450000, 1800000", "515000, 3500000" })
	void textOfStaysInTheMemoryLimitWhenOnlyTheLastCharacterNeeds2Bytes(int characters, long limit) {
		String value = textWithALateCharacterOf2Bytes(characters);
		assertTrue(RunJson.textOf(value, guardOfAllParts(NO_LIMIT)).isPresent(), "the classes are loaded");
		EvaluationGuard guard = guardOfAllParts(limit);
		long before = ALLOCATED_BYTES.getAsLong();

		assertThrows(PathMemoryLimitException.class, () -> RunJson.textOf(value, guard));

		assertIsInTheLimit(ALLOCATED_BYTES.getAsLong() - before, limit);
	}

	@ParameterizedTest(name = "{0} characters, a limit of {1} bytes")
	@CsvSource({ "450000, 1800000", "515000, 3500000" })
	void valuesStayInTheMemoryLimitWhenOnlyTheLastCharacterNeeds2Bytes(int characters, long limit) {
		InvokerPath path = InvokerPath.parse("body.$.a");
		ReceivedResponse received = json("{\"a\":{\"text\":\"" + textWithALateCharacterOf2Bytes(characters) + "\"}}");
		assertEquals(1, ResponsePath.values(path, received).size(), "the classes are loaded");
		ReadableResponse response = new ReadableResponse(received,
				new EvaluationGuard(TimeLimit.none(), limit, ALLOCATED_BYTES));
		response.existence(path);
		long before = ALLOCATED_BYTES.getAsLong();

		List<String> values = response.values(path);

		long allocated = ALLOCATED_BYTES.getAsLong() - before;
		assertAll(() -> assertEquals(List.of(), values), () -> assertIsInTheLimit(allocated, limit));
	}

	/** @return the memory of a text that ends at its limit or with its copy */
	private long allocatedByAText(int length, int partWith2Bytes, long limit) {
		char[] with1Byte = "x".repeat(length).toCharArray();
		char[] with2Bytes = textWithALateCharacterOf2Bytes(length).toCharArray();
		EvaluationGuard guard = guardOfAllParts(limit);
		long before = ALLOCATED_BYTES.getAsLong();
		GuardedBuilder text = new GuardedBuilder(guard);
		boolean isInTheLimit = true;
		for (int part = 0; part < PARTS && isInTheLimit; part++) {
			isInTheLimit = text.append(part == partWith2Bytes ? with2Bytes : with1Byte, 0, length);
		}
		long allocated = ALLOCATED_BYTES.getAsLong() - before;
		try {
			kept = text.complete();
			return ALLOCATED_BYTES.getAsLong() - before;
		}
		catch (PathMemoryLimitException atTheLimit) {
			// The exception also needs memory, so the memory before it counts.
			return allocated;
		}
	}

	private static String textWithALateCharacterOf2Bytes(int characters) {
		return "x".repeat(characters - 1) + "\u0416";
	}

	private static EvaluationGuard guardOfAllParts(long limit) {
		return EvaluationGuard.ofAllParts(TimeLimit.none(), limit, ALLOCATED_BYTES);
	}

	private static void assertIsInTheLimit(long allocated, long limit) {
		assertTrue(allocated <= limit, allocated + " bytes with a limit of " + limit);
	}

}
