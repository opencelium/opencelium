package io.opencelium.execution.path;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Executors;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import io.opencelium.execution.path.KeptBody.ParsedBody;
import io.opencelium.execution.path.MemoryBudget.Portion;
import io.opencelium.execution.testsupport.fake.ThreadMemory;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** The order of the 2 steps when other callers parse the kept bodies of an evaluation, and their JSON values end again. */
@Timeout(20)
class EvaluationStepsTest {

	private static final long MB = 1024L * 1024;

	private static final PathLimits LIMITS = new PathLimits(20, 5, 1000);

	private final ThreadMemory threadMemory = new ThreadMemory();

	private final MemoryBudget budget = new MemoryBudget(100 * MB);

	private final EvaluationSteps steps = new EvaluationSteps(Executors.newFixedThreadPool(1), threadMemory,
			System::nanoTime, budget);

	@AfterEach
	void stopTheThread() {
		steps.close();
	}

	@Test
	void evaluateForRunRepeatsTheFirstStepOnlyOnceForEachBodyWhenTheBodiesTakeTheMemoryOfEachOther() throws Exception {
		KeptBody oneBody = keptBody();
		KeptBody otherBody = keptBody();
		List<String> doneSteps = Collections.synchronizedList(new ArrayList<>());

		String answer = steps.evaluateForRun(LIMITS, List.of(oneBody, otherBody), (guard, memory) -> {
			if (memory != null) {
				doneSteps.add("second");
				return "the answer";
			}
			doneSteps.add("first");
			parseAsAnotherCaller(oneBody.isParsed() ? otherBody : oneBody);
			threadMemory.allocate(50 * MB);
			guard.checkNow();
			return "no answer, because the first step has less memory";
		});

		assertEquals("the answer", answer);
		assertEquals(List.of("first", "first", "first", "second"), doneSteps);
	}

	private KeptBody keptBody() {
		return new KeptBody(_ -> {
			throw new AssertionError("The evaluation of this test parses no body.");
		}, budget.sharedValue());
	}

	/** Needs the full budget for the parse, so the JSON value of each other body ends. */
	private void parseAsAnotherCaller(KeptBody body) {
		try (Portion allMemory = budget.take(budget.maxBytes(), 0).orElseThrow()) {
			body.keep(new ParsedBody(null, MB, LIMITS.maxResponseBytes()), allMemory);
		}
		catch (InterruptedException interrupted) {
			throw new IllegalStateException(interrupted);
		}
	}

}
