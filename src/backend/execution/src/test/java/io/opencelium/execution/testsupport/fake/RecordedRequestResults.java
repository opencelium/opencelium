package io.opencelium.execution.testsupport.fake;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import org.jspecify.annotations.Nullable;

import io.opencelium.execution.node.FilledRequest;
import io.opencelium.execution.node.RequestResults;
import io.opencelium.execution.path.ReceivedResponse;

public final class RecordedRequestResults implements RequestResults {

	private final List<Result> all = new CopyOnWriteArrayList<>();

	private Runnable step = () -> {
	};

	public void atEachResult(Runnable step) {
		this.step = step;
	}

	@Override
	public void requestEnded(int number, FilledRequest request, @Nullable ReceivedResponse response, boolean failed) {
		all.add(new Result(number, request.parts(), response, failed));
		step.run();
	}

	public List<Result> all() {
		return List.copyOf(all);
	}

	public List<String> texts() {
		return all.stream()
			.map(result -> result.number() + (result.failed() ? " failed " : " done ")
					+ (result.response() == null ? "without a response" : result.response().statusCode()))
			.toList();
	}

	public List<@Nullable Object> partsOf(String name) {
		return all.stream().<@Nullable Object>map(result -> result.request().get(name)).toList();
	}

	public record Result(int number, Map<String, ?> request, @Nullable ReceivedResponse response, boolean failed) {

	}

}
