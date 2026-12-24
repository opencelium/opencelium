package io.opencelium.execution.testsupport.fixture;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import io.opencelium.execution.path.ReceivedResponse;

/** The responses that a node of a run got, as the request client gives them. */
public final class ResponseFixture {

	/**
	 * A path whose evaluation on {@link #deepArrays()} does not end in the time of a test: each of the 4 deep scans goes
	 * through each level below the level of the scan before it, and the last name is at no level.
	 */
	public static final String ENDLESS_PATH = "$..*..*..*..zz";

	/** The number of characters of the long text in {@link #jsonOf20Mb()}. The default limit of Jackson is 1 less. */
	private static final int LONG_TEXT_LENGTH = 20_000_001;

	/** 1 MB, as the limits of a run count it. */
	public static final int MB = 1_048_576;

	private static final String CONTENT_TYPE = "Content-Type";

	private ResponseFixture() {
	}

	/** @return a response with the status code 200 and a JSON body */
	public static ReceivedResponse json(String body) {
		return ofType("application/json", body);
	}

	/** @return a response with the status code 200 and a body of the media type */
	public static ReceivedResponse ofType(String contentType, String body) {
		return new ReceivedResponse(200, Map.of(CONTENT_TYPE, List.of(contentType)), body);
	}

	/** @return a response with the headers, each with its values, and without a body */
	public static ReceivedResponse headers(Map<String, List<String>> headers) {
		return new ReceivedResponse(200, headers, "");
	}

	/** @return a response with the status code 204, which has no body */
	public static ReceivedResponse withoutBody() {
		return new ReceivedResponse(204, Map.of(), "");
	}

	/** @return a JSON object with the {@code id} 4711, whose text has the number of bytes in UTF-8 */
	public static ReceivedResponse jsonOfBytes(int bytes) {
		String start = "{\"id\": 4711, \"text\": \"";
		String end = "\"}";
		return json(start + "x".repeat(bytes - start.length() - end.length()) + end);
	}

	/**
	 * A body of approximately 20 MB, with a size below the default limit of 20 MB. A test class keeps 1 of it, because it
	 * takes a large part of the memory of the tests.
	 *
	 * @return a JSON object with the {@code id} 4711, a list of 900 texts and 1 long {@code text}
	 */
	public static ReceivedResponse jsonOf20Mb() {
		String texts = ("\"" + "x".repeat(1000) + "\",").repeat(899) + "\"" + "x".repeat(1000) + "\"";
		return json("{\"id\": 4711, \"texts\": [" + texts + "], \"text\": \"" + "x".repeat(LONG_TEXT_LENGTH) + "\"}");
	}

	/** @return a JSON object with the {@code id} 4711 and the number of levels; the object is the first level */
	public static ReceivedResponse jsonOfLevels(int levels) {
		return json("{\"id\": 4711, \"deep\": " + "[".repeat(levels - 1) + "]".repeat(levels - 1) + "}");
	}

	/** @return a JSON object with the number of small objects in {@code items}; each object has the {@code id} 1 */
	public static ReceivedResponse jsonOfItems(int items) {
		return json("{\"items\": [" + "{\"id\": 1},".repeat(items - 1) + "{\"id\": 1}]}");
	}

	/**
	 * @param firstId the {@code id} of the first object; each next object has the next number
	 * @return a JSON object with the number of objects in {@code items}, each with an {@code id} and a {@code text} of the
	 *         length
	 */
	public static ReceivedResponse jsonOfNumberedItems(int firstId, int items, int textLength) {
		String text = "x".repeat(textLength);
		return json(IntStream.range(firstId, firstId + items)
			.mapToObj(id -> "{\"id\":" + id + ",\"text\":\"" + text + "\"}")
			.collect(Collectors.joining(",", "{\"items\":[", "]}")));
	}

	/** @return 999 arrays, each in the array before it */
	public static ReceivedResponse deepArrays() {
		return json("[".repeat(999) + "]".repeat(999));
	}

}
