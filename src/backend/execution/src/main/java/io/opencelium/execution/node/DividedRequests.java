package io.opencelium.execution.node;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.BiFunction;

import io.opencelium.common.transport.RequestCounts;
import io.opencelium.common.transport.RunEndReport;
import io.opencelium.common.workflow.OnError;
import io.opencelium.execution.authentication.RequestMessages;
import io.opencelium.execution.authentication.RunStop;
import io.opencelium.execution.path.ReceivedResponse;

/// The requests of 1 execution of a node with `split`. 1 goes out after the other, so that no 2 of them are open
/// together.
final class DividedRequests {

	private static final int UNAUTHORIZED = 401;

	private final FilledDividedNode node;

	private final RunStop stop;

	private final RequestResults results;

	private final List<FailedPart> errors = new ArrayList<>();

	private int done;

	private int failed;

	private boolean wentOut;

	private boolean loginFailed;

	DividedRequests(FilledDividedNode node, RunStop stop, RequestResults results) {
		this.node = node;
		this.stop = stop;
		this.results = results;
	}

	/// Only 1 time for each object. `request` gets the body of 1 request, and `true` when an earlier one went out.
	NodeResult send(BiFunction<Object, Boolean, NodeResult> request) {
		DividedList list = node.list();
		Object body = node.node().fields().body();
		for (int number = 0; number < node.parts().size(); number++) {
			DividedList.Part part = node.parts().get(number);
			if (part.tooLarge()) {
				fail(tooLarge(number, part));
				results.requestEnded(number, new FilledRequest(Map.of()), null, true);
			}
			else if (stop.preventsTheNextRequest()) {
				return stopped();
			}
			else {
				switch (request.apply(list.bodyOf(body, part), wentOut)) {
					// Each result goes to the run before the next request goes out, so that the responses of all
					// requests are never in the memory together.
					case NodeResult.Done answered -> {
						done++;
						wentOut = true;
						results.requestEnded(number, filledRequestOf(part), answered.response(), false);
					}
					case NodeResult.FailedRequest ofTheRequest -> {
						wentOut = true;
						loginFailed = isAFailedLogin(ofTheRequest);
						fail(partOf(number, ofTheRequest));
						ReceivedResponse response = ofTheRequest.readableResponse().orElse(null);
						results.requestEnded(number, filledRequestOf(part), response, true);
					}
					case NodeResult.Stopped _ -> {
						// Only this look counts the repeat or the step that the stop prevented.
						stop.preventsTheNextRequest();
						return stopped();
					}
					case IncorrectNode incorrect -> {
						return incorrect;
					}
					case NodeResult.Divided _ ->
						throw new IllegalStateException("1 request of a list has no list of its own.");
				}
			}
			if (loginFailed || failed > 0 && list.split().onError() == OnError.STOP) {
				break;
			}
		}
		return divided();
	}

	private FilledRequest filledRequestOf(DividedList.Part part) {
		Map<String, Object> parts = new LinkedHashMap<>(node.filledRequest().parts());
		parts.put(NodeFields.BODY, node.list().filledBodyOf(parts.get(NodeFields.BODY), part));
		return new FilledRequest(parts);
	}

	/// Each next request would send the same credential again, and the external system can then lock the account.
	private static boolean isAFailedLogin(NodeResult.FailedRequest failed) {
		return failed.step() != null || Objects.equals(failed.statusCode(), UNAUTHORIZED);
	}

	private void fail(FailedPart part) {
		failed++;
		if (errors.size() < RunEndReport.MAX_ERRORS) {
			errors.add(part);
		}
	}

	private FailedPart tooLarge(int number, DividedList.Part part) {
		return new FailedPart(node.path(), number, node.list().elementOf(part), null, null,
				NodeErrorCode.ELEMENT_TOO_LARGE,
				RequestMessages.ofATooLargeElement(node.alias(), node.list().split().maxBytes()));
	}

	private static FailedPart partOf(int number, NodeResult.FailedRequest failed) {
		return new FailedPart(failed.path(), number, null, failed.step(), failed.statusCode(), failed.code(),
				failed.message());
	}

	/// A node keeps its failed requests after a stop, so it ends as failed and not as stopped. Not when the next process
	/// continues the run.
	private NodeResult stopped() {
		return failed > 0 && !stop.leavesItsNodesOpen() ? divided() : new NodeResult.Stopped(null, 0, counts());
	}

	private NodeResult divided() {
		return new NodeResult.Divided(counts(), errors, 0);
	}

	private RequestCounts counts() {
		return new RequestCounts(node.parts().size(), done, failed);
	}

}
