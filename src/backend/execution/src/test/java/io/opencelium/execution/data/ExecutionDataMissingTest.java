package io.opencelium.execution.data;

import java.util.Map;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import io.opencelium.execution.ocel.MissingReason;
import io.opencelium.execution.ocel.ValueAnswer.Missing;
import io.opencelium.execution.ocel.ValueQuestion.ItemValue;
import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.testsupport.fixture.RunFixture;

import static io.opencelium.execution.testsupport.fixture.ResponseFixture.json;
import static io.opencelium.execution.testsupport.fixture.RunFixture.DEFAULT_LIMITS;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * A reference to data that the run does not have gets a reason, and never the value of other data. The run has only the
 * response of 1 node outside a LOOP, and no reference of the test names data that this node has.
 */
class ExecutionDataMissingTest {

	private static final EvaluationThreads THREADS = new EvaluationThreads();

	@AfterAll
	static void closeTheThreads() {
		THREADS.close();
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("referencesWithoutData")
	void answerGivesAReasonWhenTheRunDoesNotHaveTheData(String reference, MissingReason reason) {
		RunFixture run = RunFixture.start(THREADS, DEFAULT_LIMITS, reference)
			.nodeEnds("getCI_1", json("{\"id\": 4711, \"items\": [1, 2]}"));

		assertEquals(new Missing(reason), run.ask(reference));
	}

	static Stream<Arguments> referencesWithoutData() {
		return Stream.of(arguments("{#getCI_2.rq.body.$.id}", MissingReason.NOT_EXECUTED),
				arguments("{#webhook.body.$.id}", MissingReason.NO_PART),
				arguments("{#global.limit}", MissingReason.NO_VARIABLE),
				arguments("{#loop_1.item.$.id}", MissingReason.NOT_EXECUTED),
				arguments("{#loop_1.index}", MissingReason.NOT_EXECUTED),
				arguments("{#getCI_2[*].rs.body.$.id}", MissingReason.NOT_EXECUTED),
				arguments("{#getCI_1[*].rs.body.$.id}", MissingReason.NO_ROUND),
				arguments("{#getCI_1[0].rs.status}", MissingReason.NO_ROUND),
				arguments("{#getCI_1.rs.body.$.items[{#loop_1.index}]}", MissingReason.NO_ROUND));
	}

	/** No header has such a long name, and a path of the header part can have 2 characters less than a reference. */
	@Test
	void answerGivesNoPlaceWhenTheReferenceToAHeaderHasTheLongestPath() {
		String reference = "{#getCI_1.rs.header.$." + "n".repeat(493) + "}";
		RunFixture run = RunFixture.start(THREADS, DEFAULT_LIMITS, reference)
			.nodeEnds("getCI_1", json("{\"id\": 4711}"));

		assertEquals(new Missing(MissingReason.NO_PLACE), run.ask(reference));
	}

	@Test
	void answerGivesNoItemWhenTheRunHasNoItemOfAConnector() {
		assertEquals(new Missing(MissingReason.NO_ITEM),
				new ExecutionData(THREADS, DEFAULT_LIMITS, Map.of()).viewOf("reader_1").answer(new ItemValue("url")));
	}

}
