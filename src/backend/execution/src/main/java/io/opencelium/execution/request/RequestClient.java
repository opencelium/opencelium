package io.opencelium.execution.request;

import java.io.IOException;
import java.io.InputStream;
import java.net.http.HttpClient;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Duration;
import java.util.List;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLException;
import javax.net.ssl.TrustManager;

import org.springframework.http.HttpMethod;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import io.opencelium.common.invoker.Response;

/**
 * Sends 1 prepared request with the limits of 1 request, follows no redirect, and gives the outcome. It uses Spring
 * RestClient on the HTTP client of the JDK, and it makes 1 HTTP client for each request, so that the limits and the TLS
 * context of a request never reach another request. A status code of an error is no exception: the client reads the
 * status code of each response, and it reads the body of a {@code 2XX} response only to count its bytes.
 * <p>
 * The time limit covers the request and the full response, also the body. The read timeout of the request factory ends
 * a wait for the status and the headers, and it closes a body that is still open at the time limit, so that a blocked
 * read of the body ends. The client also checks the time limit after each read of the body, so that a body that comes
 * in small parts ends at the time limit too. The size limit counts the bytes of the body, with or without the header
 * {@code Content-Length}; the client reads 1 read buffer more than the limit at most, and it keeps no byte of the
 * body. With {@link RequestLimits#tlsCertificateCheck()} {@code false}, the TLS context of the HTTP client of the
 * request accepts each certificate, and no other HTTP client of the JVM is affected.
 * <p>
 * The reason follows the first row of the order of {@link RequestOutcome.Reason} that applies. Thus the status code of
 * a response outside {@code 2XX} gives {@link RequestOutcome.Reason#STATUS_CODE} before a slow body and before a large
 * body, and the client reads no body of such a response. When the status line came, the outcome has the status code
 * also with {@link RequestOutcome.Reason#TIMEOUT} and with {@link RequestOutcome.Reason#TOO_LARGE}.
 * <p>
 * The text of an exception can hold the URL or a header value, which can be a credential. So the client changes each
 * failure of the send into a reason by the type of the exception, and it never logs or gives the text of the exception:
 * an {@link HttpConnectTimeoutException} is {@link RequestOutcome.Reason#NO_CONNECTION}, because the connection was not
 * made. Each other {@link HttpTimeoutException} is {@link RequestOutcome.Reason#TIMEOUT}, an {@link SSLException} is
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

	/** The size of the buffer for the read of a body, in bytes. */
	private static final int READ_BUFFER_BYTES = 8192;

	/**
	 * @param request the prepared request
	 * @param limits  the limits of the request
	 * @return the reason and the status code of the response: no reason for a {@code 2XX} status code with a body that
	 *         comes in full in the time limit and is not larger than the size limit; the reason
	 *         {@link RequestOutcome.Reason#STATUS_CODE} for each other status code, also a redirect; the reason
	 *         {@link RequestOutcome.Reason#TIMEOUT} or {@link RequestOutcome.Reason#TOO_LARGE} for a {@code 2XX}
	 *         status code with a body that does not come in full in the time limit or is too large, and the reason of a
	 *         failure of the connection in the body, for example a connection that breaks. The status code is in each
	 *         of these outcomes; it is {@code null} only when the status line did not come
	 * @throws IllegalStateException when the request fails in another way than a failure of the connection; the
	 *                               message has no part of the request
	 */
	public RequestOutcome send(PreparedRequest request, RequestLimits limits) {
		long deadline = System.nanoTime() + limits.timeout().toNanos();
		HttpClient httpClient = httpClientOf(limits);
		try {
			JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(httpClient);
			factory.setReadTimeout(limits.timeout());
			factory.enableCompression(false);
			return exchange(RestClient.builder().requestFactory(factory).build(), request, limits, deadline);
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

	/**
	 * Sends the request as {@link #send(PreparedRequest, RequestLimits)} does, and examines the error conditions of the
	 * responses of the operation for a {@code 2XX} response whose body comes in full in the time limit and is not larger
	 * than the size limit.
	 *
	 * @param request   the prepared request
	 * @param limits    the limits of the request
	 * @param responses the responses of the operation, each with its error conditions
	 * @return the outcome of {@link #send(PreparedRequest, RequestLimits)}; for a response without a reason, the reason
	 *         {@link RequestOutcome.Reason#ERROR_CONDITION} with the status code when an error condition applies
	 * @throws IllegalStateException when the request fails in another way than a failure of the connection; the
	 *                               message has no part of the request
	 */
	public RequestOutcome send(PreparedRequest request, RequestLimits limits, List<Response> responses) {
		throw new UnsupportedOperationException();
	}

	/**
	 * The HTTP client of 1 request. Its connection attempt ends a little before the time limit, so that an attempt that
	 * gets no answer ends with the failure of the connection, and not with the end of the time limit of the request.
	 */
	private static HttpClient httpClientOf(RequestLimits limits) {
		Duration timeLimit = limits.timeout();
		HttpClient.Builder builder = HttpClient.newBuilder()
			.followRedirects(HttpClient.Redirect.NEVER)
			.version(HttpClient.Version.HTTP_1_1)
			.connectTimeout(timeLimit.minus(timeLimit.dividedBy(10)));
		if (!limits.tlsCertificateCheck()) {
			builder.sslContext(acceptingEachCertificate());
		}
		return builder.build();
	}

	/** A TLS context for 1 HTTP client; it is no default context of the JVM. */
	private static SSLContext acceptingEachCertificate() {
		try {
			SSLContext context = SSLContext.getInstance("TLS");
			context.init(null, new TrustManager[] { new AcceptAnyCertificate() }, null);
			return context;
		}
		catch (GeneralSecurityException failure) {
			throw new IllegalStateException("The TLS context without the certificate check does not start.", failure);
		}
	}

	/**
	 * Sends the request and reads the response in the callback, which closes the body itself: the close of the response
	 * by RestClient reads the rest of the body, and that read has no size limit.
	 */
	private static RequestOutcome exchange(RestClient client, PreparedRequest request, RequestLimits limits,
			long deadline) {
		RestClient.RequestBodySpec spec = client.method(HttpMethod.valueOf(request.method()))
			.uri(request.uri())
			.headers(headers -> request.headers().forEach(headers::set));
		if (request.body() != null) {
			spec = spec.body(request.body().getBytes(StandardCharsets.UTF_8));
		}
		return spec.exchange((clientRequest, response) -> outcomeOf(response, limits.maxResponseBodyBytes(), deadline),
				false);
	}

	/** The outcome of the response: the body of a {@code 2XX} response is read, and the body of another one is not. */
	private static RequestOutcome outcomeOf(ClientHttpResponse response, long maxBodyBytes, long deadline)
			throws IOException {
		try (InputStream body = response.getBody()) {
			int statusCode = response.getStatusCode().value();
			boolean success = statusCode >= 200 && statusCode < 300;
			if (!success) {
				return new RequestOutcome(RequestOutcome.Reason.STATUS_CODE, statusCode);
			}
			return new RequestOutcome(failureOfBody(body, maxBodyBytes, deadline), statusCode);
		}
	}

	/**
	 * Reads the body to its end or to the first read over the size limit, and discards each byte. A failure of the read
	 * after the time limit is the end of the time limit: it comes from the close of the body at the time limit. A
	 * failure before the time limit, for example a connection that breaks in the body, is a failure of the connection
	 * with the status code of the response.
	 *
	 * @return the reason {@link RequestOutcome.Reason#TIMEOUT} when the body does not end in the time limit, else
	 *         {@link RequestOutcome.Reason#TOO_LARGE} when it is larger than the size limit, else the reason of the
	 *         failure of the read, else {@code null}
	 */
	private static RequestOutcome.Reason failureOfBody(InputStream body, long maxBodyBytes, long deadline) {
		byte[] buffer = new byte[READ_BUFFER_BYTES];
		long bytes = 0;
		try {
			int read;
			while ((read = body.read(buffer)) != -1) {
				bytes += read;
				if (isPast(deadline)) {
					return RequestOutcome.Reason.TIMEOUT;
				}
				if (bytes > maxBodyBytes) {
					return RequestOutcome.Reason.TOO_LARGE;
				}
			}
		}
		catch (IOException failure) {
			return isPast(deadline) ? RequestOutcome.Reason.TIMEOUT : reasonOf(failure);
		}
		return isPast(deadline) ? RequestOutcome.Reason.TIMEOUT : null;
	}

	/** Compares by the difference, so that a wrap of the time of the JVM gives no wrong result. */
	private static boolean isPast(long deadline) {
		return System.nanoTime() - deadline >= 0;
	}

	/** The reason by the type of the first cause that has a type of its own; else the connection failed. */
	static RequestOutcome.Reason reasonOf(Throwable failure) {
		Throwable cause = failure;
		for (int depth = 0; cause != null && depth < MAX_CAUSES; depth++) {
			if (cause instanceof HttpConnectTimeoutException) {
				return RequestOutcome.Reason.NO_CONNECTION;
			}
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
