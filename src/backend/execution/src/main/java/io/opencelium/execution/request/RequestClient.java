package io.opencelium.execution.request;

import java.net.http.HttpClient;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;

import javax.net.ssl.SSLException;

import org.springframework.http.HttpMethod;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * Sends 1 prepared request with the limits of 1 request, follows no redirect, and gives the outcome. It uses Spring
 * RestClient on the HTTP client of the JDK, and it makes 1 HTTP client for each request, so that the limits of a
 * request never reach another request. A status code of an error is no exception: the client reads the status code of each
 * response, and it reads no body.
 * <p>
 * The text of an exception can hold the URL or a header value, which can be a credential. So the client changes each
 * failure of the send into a reason by the type of the exception, and it never logs or gives the text of the exception:
 * an {@link HttpTimeoutException} is {@link RequestOutcome.Reason#TIMEOUT}, an {@link SSLException} is
 * {@link RequestOutcome.Reason#TLS}, and each other failure of the connection is
 * {@link RequestOutcome.Reason#NO_CONNECTION}. A failure that is no failure of the connection, for example a header
 * that the HTTP client refuses, is an {@link IllegalStateException} with the name of the exception class and no cause.
 */
@Component(RequestClient.BEAN_NAME)
public final class RequestClient {

	/** The name of the bean, in the form of the name of {@link RequestBuilder}. */
	static final String BEAN_NAME = "executionRequestClient";

	/** The longest chain of causes that the client reads for the type of a failure. */
	private static final int MAX_CAUSES = 16;

	/**
	 * @param request the prepared request
	 * @param limits  the limits of the request
	 * @return the reason and the status code of the response: no reason for a {@code 2XX} status code, and the reason
	 *         {@link RequestOutcome.Reason#STATUS_CODE} for each other status code, also a redirect; no status code
	 *         when no response came
	 * @throws IllegalStateException when the request fails in another way than a failure of the connection; the
	 *                               message has no part of the request
	 */
	public RequestOutcome send(PreparedRequest request, RequestLimits limits) {
		HttpClient httpClient = HttpClient.newBuilder()
			.followRedirects(HttpClient.Redirect.NEVER)
			.version(HttpClient.Version.HTTP_1_1)
			.connectTimeout(limits.timeout())
			.build();
		try {
			JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(httpClient);
			factory.setReadTimeout(limits.timeout());
			factory.enableCompression(false);
			return outcomeOf(statusCodeOf(RestClient.builder().requestFactory(factory).build(), request));
		}
		catch (RestClientException failure) {
			return new RequestOutcome(reasonOf(failure), null);
		}
		catch (RuntimeException failure) {
			// No cause: the text of the exception can hold the URL or a header value.
			throw new IllegalStateException(
					"The request failed with an exception of the class " + failure.getClass().getName() + ".");
		}
		finally {
			httpClient.shutdownNow();
		}
	}

	/** The status code of the response, without a body and without an exception for a status code of an error. */
	private static int statusCodeOf(RestClient client, PreparedRequest request) {
		RestClient.RequestBodySpec spec = client.method(HttpMethod.valueOf(request.method()))
			.uri(request.uri())
			.headers(headers -> request.headers().forEach(headers::set));
		if (request.body() != null) {
			spec = spec.body(request.body().getBytes(StandardCharsets.UTF_8));
		}
		return spec.exchange((clientRequest, response) -> response.getStatusCode().value());
	}

	private static RequestOutcome outcomeOf(int statusCode) {
		boolean success = statusCode >= 200 && statusCode < 300;
		return new RequestOutcome(success ? null : RequestOutcome.Reason.STATUS_CODE, statusCode);
	}

	/** The reason by the type of the first cause that has a type of its own; else the connection failed. */
	private static RequestOutcome.Reason reasonOf(Throwable failure) {
		Throwable cause = failure;
		for (int depth = 0; cause != null && depth < MAX_CAUSES; depth++) {
			if (cause instanceof HttpTimeoutException) {
				return RequestOutcome.Reason.TIMEOUT;
			}
			if (cause instanceof SSLException) {
				return RequestOutcome.Reason.TLS;
			}
			cause = cause.getCause();
		}
		return RequestOutcome.Reason.NO_CONNECTION;
	}

}
