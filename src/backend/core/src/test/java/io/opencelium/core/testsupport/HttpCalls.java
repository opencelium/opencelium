package io.opencelium.core.testsupport;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import com.jayway.jsonpath.JsonPath;
import org.springframework.http.HttpHeaders;

import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Requests over a real connection to the application, for a test of the time until the full response is sent. The test
 * starts the application with a random port and with {@value #SERVER_ADDRESS} as {@code server.address}: with the exact
 * address, no other process of the machine can answer on that port.
 *
 * @param port the port of the application
 */
public record HttpCalls(int port) {

	public static final String SERVER_ADDRESS = "127.0.0.1";

	/** Shorter than the 5 seconds for which a request waits in line. */
	private static final Duration AT_ONCE = Duration.ofSeconds(4);

	/** Far longer than each correct request of a test. */
	private static final Duration LONG_WAIT = Duration.ofSeconds(20);

	private static final HttpClient HTTP = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();

	/** Sends a request without a body, with the session JWT of the OpenCelium user. */
	public CompletableFuture<HttpResponse<String>> send(LoggedInUser user, String method, String path) {
		return send(user, method, path, null, "");
	}

	/**
	 * Sends a request with the session JWT of the OpenCelium user and with {@code If-Match: "1"}, which only a change
	 * reads.
	 *
	 * @param mediaType the media type of the body; {@code null} for a request without it
	 */
	public CompletableFuture<HttpResponse<String>> send(LoggedInUser user, String method, String path, String mediaType,
			String body) {
		HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://" + SERVER_ADDRESS + ":" + port + path))
			.header(HttpHeaders.AUTHORIZATION, "Bearer " + user.sessionJwt())
			.header(HttpHeaders.IF_MATCH, "\"1\"")
			.method(method, body.isEmpty() ? HttpRequest.BodyPublishers.noBody()
					: HttpRequest.BodyPublishers.ofString(body));
		if (mediaType != null) {
			request.header(HttpHeaders.CONTENT_TYPE, mediaType);
		}
		return HTTP.sendAsync(request.build(), HttpResponse.BodyHandlers.ofString());
	}

	/**
	 * Starts a {@code GET} request and gives back its connection after the first character of the response, so core is
	 * sending the response then. A response that is larger than the buffers of the connection does not end before the
	 * test closes the connection.
	 */
	public Socket startAndStopReading(LoggedInUser user, String path) throws IOException {
		Socket connection = new Socket();
		connection.setReceiveBufferSize(4_096);
		connection.setSoTimeout((int) LONG_WAIT.toMillis());
		connection.connect(new InetSocketAddress(SERVER_ADDRESS, port));
		connection.getOutputStream()
			.write(("GET " + path + " HTTP/1.1\r\nHost: localhost\r\nAuthorization: Bearer " + user.sessionJwt()
					+ "\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
		assertThat(connection.getInputStream().read()).as("the first character of the response").isEqualTo('H');
		return connection;
	}

	/**
	 * Sends a multipart request with only the start of the body that it announces, so a read of the body does not end.
	 *
	 * @param token the bearer token of the request
	 * @param wait  the longest time until the response
	 * @return the status code of the response
	 */
	public int statusOfAMultipartRequestWithoutItsEnd(String token, String method, String path, Duration wait)
			throws IOException {
		String start = "--oc\r\nContent-Disposition: form-data; name=\"files\"; filename=\"a.xml\"\r\n\r\n<invoker/>";
		try (Socket connection = new Socket()) {
			connection.setSoTimeout((int) wait.toMillis());
			connection.connect(new InetSocketAddress(SERVER_ADDRESS, port));
			connection.getOutputStream()
				.write((method + " " + path + " HTTP/1.1\r\nHost: localhost\r\nAuthorization: Bearer " + token
						+ "\r\nContent-Type: multipart/form-data; boundary=oc\r\nContent-Length: " + (start.length() + 1_000)
						+ "\r\n\r\n" + start).getBytes(StandardCharsets.US_ASCII));
			String statusLine = new String(connection.getInputStream().readNBytes(12), StandardCharsets.US_ASCII);
			assertThat(statusLine).as("the start of the response").matches("HTTP/1\\.1 \\d{3}");
			return Integer.parseInt(statusLine.substring(9));
		}
	}

	/** The request gets the status code before a request in line would give up. */
	public static void assertStatusAtOnce(CompletableFuture<HttpResponse<String>> request, int status, String text)
			throws Exception {
		assertThat(request.get(AT_ONCE.toSeconds(), TimeUnit.SECONDS).statusCode()).as(text).isEqualTo(status);
	}

	/** The response of a request that can wait in line. */
	public static HttpResponse<String> responseOf(CompletableFuture<HttpResponse<String>> request) throws Exception {
		return request.get(LONG_WAIT.toSeconds(), TimeUnit.SECONDS);
	}

	/**
	 * Each request gets the status code 503 with the error code. Exactly 1 of them gets it at once, because no more
	 * requests can wait, and the others get it after their wait.
	 */
	public static void assertAllBusyAndOnlyOneAtOnce(List<CompletableFuture<HttpResponse<String>>> requests, String code)
			throws Exception {
		CompletableFuture.anyOf(requests.toArray(CompletableFuture[]::new)).get(AT_ONCE.toSeconds(), TimeUnit.SECONDS);
		assertThat(requests.stream().filter(CompletableFuture::isDone)).as("the requests that did not wait").hasSize(1);

		for (CompletableFuture<HttpResponse<String>> request : requests) {
			HttpResponse<String> response = responseOf(request);
			String name = response.request().method() + " " + response.request().uri();
			assertThat(response.statusCode()).as(name).isEqualTo(503);
			if (!"HEAD".equals(response.request().method())) {
				assertThat(JsonPath.<String>read(response.body(), "$.code")).as("the error code of " + name)
					.isEqualTo(code);
			}
		}
	}

}
