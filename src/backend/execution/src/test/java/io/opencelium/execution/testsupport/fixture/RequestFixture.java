package io.opencelium.execution.testsupport.fixture;

import java.util.List;
import java.util.Map;
import java.util.function.Function;

import io.opencelium.execution.data.NodeRequest;
import io.opencelium.execution.data.RequestPart;
import io.opencelium.execution.node.FilledRequest;

/** The requests that a node of a run sent, as the engine gives them at the end of the node. */
public final class RequestFixture {

	private RequestFixture() {
	}

	/**
	 * @param json the field {@code request} of a node as JSON, with the value of each reference and of each expression,
	 *             for example <code>{"query": {"state": "new"}, "body": {"Title": "Router"}}</code>
	 * @return the request; it does not have a part that is not in the JSON
	 */
	public static NodeRequest request(String json) {
		return request((Map<?, ?>) JsonFixture.valueOf(json));
	}

	/**
	 * @param parts the value of each part that the request has, by the name of the part, as {@link FilledRequest} has them.
	 *              A {@link FilledRequest.SecretPart} is a part that got the value of a secret global variable.
	 * @return the request; it does not have a part that is not in the map
	 */
	public static NodeRequest request(Map<?, ?> parts) {
		return new NodeRequest(part(parts, "path"), part(parts, "query"), part(parts, "header"), part(parts, "body"));
	}

	/**
	 * @param secretPart the part that got the value of a secret global variable: {@code path}, {@code query},
	 *                   {@code header} or {@code body}
	 * @param json       the other parts of the request, as for {@link #request}
	 * @return the request, in which the engine marked the part
	 */
	public static NodeRequest requestWithSecretIn(String secretPart, String json) {
		Map<?, ?> parts = (Map<?, ?>) JsonFixture.valueOf(json);
		Function<String, RequestPart> partOf = name -> name.equals(secretPart) ? new RequestPart.Secret()
				: part(parts, name);
		return new NodeRequest(partOf.apply("path"), partOf.apply("query"), partOf.apply("header"),
				partOf.apply("body"));
	}

	/** @return a request that has only the body */
	public static NodeRequest withBody(Object body) {
		return new NodeRequest(new RequestPart.None(), new RequestPart.None(), new RequestPart.None(),
				new RequestPart.Content(body));
	}

	/** @return a request that has only the query {@code state=new} and the body */
	public static NodeRequest withQueryAndBody(Object body) {
		return new NodeRequest(new RequestPart.None(), new RequestPart.Content(Map.of("state", "new")),
				new RequestPart.None(), new RequestPart.Content(body));
	}

	/**
	 * @param levels the levels of the body; the object is the first one, and the others are arrays, each in the array
	 *               before it
	 * @return the body of a request: a JSON object with the {@code id} 4711
	 */
	public static Map<String, Object> bodyOfLevels(int levels) {
		List<Object> arrays = List.of();
		for (int level = 2; level < levels; level++) {
			arrays = List.of(arrays);
		}
		return Map.of("id", 4711, "deep", arrays);
	}

	private static RequestPart part(Map<?, ?> parts, String name) {
		if (!parts.containsKey(name)) {
			return new RequestPart.None();
		}
		return switch (parts.get(name)) {
			case FilledRequest.SecretPart _ -> new RequestPart.Secret();
			case null, default -> new RequestPart.Content(parts.get(name));
		};
	}

}
