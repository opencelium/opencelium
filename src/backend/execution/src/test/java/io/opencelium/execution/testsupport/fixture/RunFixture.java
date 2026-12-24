package io.opencelium.execution.testsupport.fixture;

import io.opencelium.execution.data.ExecutionData;
import io.opencelium.execution.ocel.ValueAnswer;
import io.opencelium.execution.ocel.ValueQuestion.ReferenceValue;
import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.path.PathLimits;
import io.opencelium.execution.path.ReceivedResponse;
import io.opencelium.execution.reference.WorkflowReference;
import io.opencelium.execution.reference.WorkflowReference.Found;

/**
 * 1 run of a workflow, in which this class has the role of the engine: it makes the execution data at the start, it
 * writes the result of each node that ends, and it asks for the value of a reference of the last node.
 */
public final class RunFixture {

	/** The defaults of the 3 installation settings. */
	public static final PathLimits DEFAULT_LIMITS = new PathLimits(20, 5, 1000);

	/** The last node of the workflow, which reads the results of the other nodes. */
	private static final String READER = "reader_1";

	private final ExecutionData data;

	private RunFixture(ExecutionData data) {
		this.data = data;
	}

	/** @return a run that starts with the limits; no node has a result */
	public static RunFixture start(EvaluationThreads evaluations, PathLimits limits) {
		return new RunFixture(new ExecutionData(evaluations, limits));
	}

	/** The node ends with a response. */
	public RunFixture nodeEnds(String alias, ReceivedResponse response) {
		data.nodeEnded(alias, response);
		return this;
	}

	/** The node ends, and it got no response to its request. */
	public RunFixture nodeEndsWithoutResponse(String alias) {
		data.nodeEndedWithoutResponse(alias);
		return this;
	}

	/**
	 * @param reference the text of 1 correct reference, for example <code>{#createCI_1.rs.body.$.id}</code>
	 * @return the answer that the last node gets
	 */
	public ValueAnswer ask(String reference) {
		return data.viewOf(READER).answer(new ReferenceValue(read(reference)));
	}

	private static WorkflowReference read(String text) {
		if (WorkflowReference.readText(text).iterator().next() instanceof Found found) {
			return found.reference();
		}
		throw new IllegalArgumentException("This text is not a correct reference: " + text);
	}

}
