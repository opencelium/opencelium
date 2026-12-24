package io.opencelium.execution.ocel;

import java.lang.management.ManagementFactory;
import java.util.Collections;
import java.util.List;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.path.InvokerPath;
import io.opencelium.execution.path.PathLimits;
import io.opencelium.execution.path.PathSource;
import io.opencelium.execution.path.PathValue;
import io.opencelium.execution.path.PathValue.JsonText;
import io.opencelium.execution.testsupport.fake.FakeRunValues;

import static io.opencelium.execution.testsupport.assertion.CalculationAssertions.assertCalculated;
import static io.opencelium.execution.testsupport.assertion.CalculationAssertions.assertFailed;
import static io.opencelium.execution.testsupport.fixture.CalculationFixture.value;
import static io.opencelium.execution.testsupport.fixture.ResponseFixture.MB;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

/**
 * The memory limit of a calculation is for the memory of a value and not for its JSON text, which needs only a small part
 * of it. The calculation estimates the memory. The test compares the estimate with the memory that this JVM uses for the
 * value, as a run reads it. The estimate is not much lower, because then the limit protects the process no more. And it
 * is at most 2 times the memory, because then the limit refuses a value for which there is memory.
 */
class MemoryEstimateTest {

	private static final EvaluationThreads THREADS = new EvaluationThreads();

	private static final String REFERENCE = "{#large_1.rs.body.$}";

	@AfterAll
	static void stopThreads() {
		THREADS.close();
	}

	/**
	 * Each form is 1 list that has the elements many times. An empty list and an empty object need much less memory than
	 * the ones with 1 value, so the forms have both.
	 */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			numbers    ; 4711, 47.11              ; 700000
			texts      ; "aaaaaaaaaaaaaaaaaaaa"   ; 700000
			lists      ; [], [true]               ; 500000
			objects    ; {}, {"id": 4711}         ; 200000
			""")
	void valueAppliesTheMemoryLimitToTheMemoryOfTheValueWhenARunReadsManySmallValues(String form, String elements,
			int times) {
		long before = usedMemory();
		Object list = readByARun("[" + String.join(",", Collections.nCopies(times, elements)) + "]");
		int measuredMb = Math.toIntExact((usedMemory() - before) / MB);
		FakeRunValues values = new FakeRunValues().withValue(REFERENCE, list);

		assertFailed(CalculationError.ABOVE_LIMIT, 0,
				value(REFERENCE + " exists", values, new CalculationLimits(measuredMb * 8 / 10, 60)));
		assertCalculated("true", value(REFERENCE + " exists", values, new CalculationLimits(measuredMb * 2, 60)));
	}

	/** Reads the text as a run reads a value that it keeps. Only the value stays in the memory. */
	private static Object readByARun(String json) {
		PathValue read = THREADS
			.values(new InvokerPath(PathSource.BODY, "$"), List.of(new JsonText(json)), new PathLimits(100, 60, 10_000))
			.getFirst();
		return assertInstanceOf(PathValue.Found.class, read).value();
	}

	/** @return the bytes of the objects in the heap after a full garbage collection */
	private static long usedMemory() {
		System.gc();
		return ManagementFactory.getMemoryMXBean().getHeapMemoryUsage().getUsed();
	}

}
