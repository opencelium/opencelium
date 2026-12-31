package io.opencelium.execution.testsupport.fixture;

import java.util.List;
import java.util.concurrent.Executors;
import java.util.function.LongSupplier;

import org.jspecify.annotations.Nullable;

import io.opencelium.common.workflow.OrderEntry;
import io.opencelium.common.workflow.OrderEntry.Loop;
import io.opencelium.common.workflow.OrderEntry.Step;
import io.opencelium.execution.node.ElementValues;
import io.opencelium.execution.node.NodeInput;
import io.opencelium.execution.node.NodeSplit;
import io.opencelium.execution.ocel.ElementViews;
import io.opencelium.execution.ocel.MissingReason;
import io.opencelium.execution.ocel.RunValues;
import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.testsupport.fake.FakeRunValues;

import static io.opencelium.execution.testsupport.fixture.NodeFixture.withOrder;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.withSplit;

/// The source list of an element form: the tickets of `getTickets_1`, each with an `id` and a `title`.
public final class ElementFixture {

	public static final String ID = "{#getTickets_1.rs.body.$.result[*].id}";

	public static final String TITLE = "{#getTickets_1.rs.body.$.result[*].title}";

	private static final List<OrderEntry> ORDER = List.of(new Step("getTickets_1"),
			new Loop("loop_1", List.of(new Step("createCI_1"), new Loop("loop_2", List.of(new Step("createPort_1"))),
					new Step("closeCI_1"))),
			new Step("createTickets_1"));

	private ElementFixture() {
	}

	public static NodeInput withElementForm(NodeInput node, NodeSplit split) {
		return withOrder(withSplit(node, split), ORDER);
	}

	/// For a node without a description of 1 element: it never asks for the views.
	public static ElementValues noElementForm() {
		return () -> {
			throw new AssertionError("Only a node with a description of 1 element asks for the views.");
		};
	}

	public static ElementValues elements(RunValues... views) {
		return () -> new ElementViews.OfEachElement(List.of(views));
	}

	public static ElementValues withoutASourceList(RunValues view) {
		return () -> new ElementViews.WithoutAList(view, reference -> false);
	}

	/// Only a read of the elements of a list goes above the memory limit, and each other read of a value stays in it.
	/// The caller closes the threads.
	public static EvaluationThreads threadsWithoutMemoryForElements() {
		LongSupplier allocatedBytes = () -> isReadingElements() ? Long.MAX_VALUE / 2 : 0;
		return new EvaluationThreads(Executors.newSingleThreadExecutor(), allocatedBytes);
	}

	private static boolean isReadingElements() {
		return StackWalker.getInstance()
			.walk(frames -> frames.anyMatch(frame -> frame.getMethodName().equals("elementTexts")));
	}

	public static FakeRunValues ticket(int id, @Nullable Object title) {
		return new FakeRunValues().withValue(ID, id).withValue(TITLE, title);
	}

	public static FakeRunValues ticketWithoutTitle(int id) {
		return new FakeRunValues().withValue(ID, id).withMissing(TITLE, MissingReason.NO_PLACE);
	}

}
