package io.opencelium.core.testsupport.assertion;

import java.net.http.HttpResponse;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Checks of a response that a test gets through the network from an application on a random port. Another process on
 * the same machine can answer in place of the application, so the message of a failure names the address of the
 * request and shows the headers and the start of the body: they tell which server sent the response.
 */
public final class HttpAssertions {

	/** The number of characters of the body in the message of a failure. */
	private static final int SHOWN_BODY = 1_000;

	private HttpAssertions() {
	}

	/**
	 * @param description the name of the request in the message of a failure, for example {@code login}
	 * @param response    the response under test
	 * @param expected    the status code that the response must have
	 */
	public static void assertStatusCode(String description, HttpResponse<String> response, int expected) {
		assertThat(response.statusCode())
			.as("the status code of the %s: %s %s gave the headers %s and the body <%s>", description,
					response.request().method(), response.uri(), response.headers().map(), startOf(response.body()))
			.isEqualTo(expected);
	}

	private static String startOf(String body) {
		return body.length() <= SHOWN_BODY ? body : body.substring(0, SHOWN_BODY) + "...";
	}

}
