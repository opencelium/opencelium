package io.opencelium.execution.request;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.http.HttpClient;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpTimeoutException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLException;
import javax.net.ssl.TrustManager;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import io.opencelium.common.invoker.Response;
import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.path.PathTimeLimitException;
import io.opencelium.execution.path.ReceivedResponse;
import io.opencelium.execution.path.ResponsePath;

/**
 * Sends 1 prepared request with the limits of 1 request, follows no redirect, and gives the outcome. It uses Spring
 * RestClient on the HTTP client of the JDK, and it makes 1 HTTP client for each request, so that the limits and the TLS
 * context of a request never reach another request. A status code of an error is no exception: the client reads the
 * status code of each response, and it reads the body of a {@code 2XX} response to count its bytes.
 * <p>
 * The time limit covers the request, the full response, also the body, and the evaluation of the error conditions. The
 * read timeout of the request factory ends a wait for the status and the headers, and it closes a body that is still
 * open at the time limit, so that a blocked read of the body ends. The client also checks the time limit after each
 * read of the body, so that a body that comes in small parts ends at the time limit too. The size limit counts the
 * bytes of the body, with or without the header {@code Content-Length}; the client reads 1 read buffer more than the
 * limit at most. With {@link RequestLimits#tlsCertificateCheck()} {@code false}, the TLS context of the HTTP client of
 * the request accepts each certificate, and no other HTTP client of the JVM is affected.
 * <p>
 * The client keeps the body of a {@code 2XX} response, up to the size limit, only when an error condition of the
 * response of the operation that applies to the status code reads the body: it has a path {@code body.$} or a
 * {@code contains} without a path. The client decodes the kept body with the charset of the header
 * {@code Content-Type}, else with UTF-8. Without such an error condition it keeps no byte of the body. An error
 * condition that reads only the headers needs no body.
 * <p>
 * The reason follows the first row of the order of {@link RequestOutcome.Reason} that applies. Thus the status code of
 * a response outside {@code 2XX} gives {@link RequestOutcome.Reason#STATUS_CODE} before a slow body and before a large
 * body, and the client reads no body of such a response. A body that does not come in full in the time limit or is
 * too large gives its reason before the error conditions, which the client examines only for a complete body. An
 * evaluation of the error conditions that does not end in the time limit gives {@link RequestOutcome.Reason#TIMEOUT}.
 * When the status line came, the outcome has the status code also with {@link RequestOutcome.Reason#TIMEOUT} and with
 * {@link RequestOutcome.Reason#TOO_LARGE}.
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

	private final EvaluationThreads evaluationThreads;

	/**
	 * @param evaluationThreads evaluates the error conditions of a response, with the time limit of the request
	 */
	public RequestClient(EvaluationThreads evaluationThreads) {
		this.evaluationThreads = evaluationThreads;
	}

	/**
	 * Sends the request without error conditions: a {@code 2XX} response with a complete body is a success.
	 *
	 * @param request the prepared request
	 * @param limits  the limits of the request
	 * @return the outcome of {@link #send(PreparedRequest, RequestLimits, List)} for an operation without error
	 *         conditions
	 * @throws IllegalStateException when the request fails in another way than a failure of the connection; the
	 *                               message has no part of the request
	 */
	public RequestOutcome send(PreparedRequest request, RequestLimits limits) {
		return send(request, limits, List.of());
	}

	/**
	 * Sends the request and examines the error conditions of the responses of the operation for a {@code 2XX} response
	 * whose body comes in full in the time limit and is not larger than the size limit. The time limit also limits the
	 * evaluation of the error conditions.
	 *
	 * @param request   the prepared request
	 * @param limits    the limits of the request
	 * @param responses the responses of the operation, each with its error conditions
	 * @return the reason and the status code of the response: no reason for a {@code 2XX} status code with a body that
	 *         comes in full in the time limit and is not larger than the size limit, and with no error condition that
	 *         applies; the reason {@link RequestOutcome.Reason#STATUS_CODE} for each other status code, also a
	 *         redirect; the reason {@link RequestOutcome.Reason#TIMEOUT} or {@link RequestOutcome.Reason#TOO_LARGE} for
	 *         a {@code 2XX} status code with a body that does not come in full in the time limit or is too large, and
	 *         also when the evaluation of the error conditions does not end in the time limit, and the reason of a
	 *         failure of the connection in the body, for example a connection that breaks; the reason
	 *         {@link RequestOutcome.Reason#ERROR_CONDITION} for a {@code 2XX} status code with a complete body when an
	 *         error condition applies. The status code is in each of these outcomes; it is {@code null} only when the
	 *         status line did not come
	 * @throws IllegalStateException when the request fails in another way than a failure of the connection; the
	 *                               message has no part of the request
	 */
	public RequestOutcome send(PreparedRequest request, RequestLimits limits, List<Response> responses) {
		long deadline = System.nanoTime() + limits.timeout().toNanos();
		HttpClient httpClient = httpClientOf(limits);
		try {
			JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(httpClient);
			factory.setReadTimeout(limits.timeout());
			factory.enableCompression(false);
			return exchange(RestClient.builder().requestFactory(factory).build(), request, limits, responses,
					deadline);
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
	private RequestOutcome exchange(RestClient client, PreparedRequest request, RequestLimits limits,
			List<Response> responses, long deadline) {
		RestClient.RequestBodySpec spec = client.method(HttpMethod.valueOf(request.method()))
			.uri(request.uri())
			.headers(headers -> request.headers().forEach(headers::set));
		if (request.body() != null) {
			spec = spec.body(request.body().getBytes(StandardCharsets.UTF_8));
		}
		return spec.exchange(
				(clientRequest, response) -> outcomeOf(response, limits.maxResponseBodyBytes(), responses, deadline),
				false);
	}

	/**
	 * The outcome of the response: the body of a {@code 2XX} response is read, and the body of another one is not. The
	 * error conditions come last, for a body that was read in full.
	 */
	private RequestOutcome outcomeOf(ClientHttpResponse response, long maxBodyBytes, List<Response> responses,
			long deadline) throws IOException {
		try (InputStream body = response.getBody()) {
			int statusCode = response.getStatusCode().value();
			boolean success = statusCode >= 200 && statusCode < 300;
			if (!success) {
				return new RequestOutcome(RequestOutcome.Reason.STATUS_CODE, statusCode);
			}
			Charset keptAs = ResponsePath.needsBody(responses, statusCode) ? charsetOf(response.getHeaders()) : null;
			BodyRead read = read(body, maxBodyBytes, deadline, keptAs);
			if (read.failure() != null) {
				return new RequestOutcome(read.failure(), statusCode);
			}
			ReceivedResponse received = new ReceivedResponse(statusCode, headersOf(response.getHeaders()), read.text());
			try {
				boolean error = evaluationThreads.errorConditionApplies(responses, received, deadline);
				return new RequestOutcome(error ? RequestOutcome.Reason.ERROR_CONDITION : null, statusCode);
			}
			catch (PathTimeLimitException timeLimitEnded) {
				return new RequestOutcome(RequestOutcome.Reason.TIMEOUT, statusCode);
			}
		}
	}

	/**
	 * Reads the body to its end or to the first read over the size limit. The result holds the body as text, decoded
	 * with the charset, only when the charset is given; else the client keeps no byte of the body, and the text is
	 * empty. A failure of the read after the time limit is the end of the time limit: it comes from the close of the
	 * body at the time limit. A failure before the time limit, for example a connection that breaks in the body, is a
	 * failure of the connection with the status code of the response.
	 *
	 * @param keptAs the charset to decode the body with; {@code null} when no error condition reads the body
	 * @return the failure {@link RequestOutcome.Reason#TIMEOUT} when the body does not end in the time limit, else
	 *         {@link RequestOutcome.Reason#TOO_LARGE} when it is larger than the size limit, else the reason of the
	 *         failure of the read; no failure and the text of the body otherwise
	 */
	private static BodyRead read(InputStream body, long maxBodyBytes, long deadline, Charset keptAs) {
		byte[] buffer = new byte[READ_BUFFER_BYTES];
		ByteArrayOutputStream content = keptAs == null ? null : new ByteArrayOutputStream();
		long bytes = 0;
		try {
			int read;
			while ((read = body.read(buffer)) != -1) {
				bytes += read;
				if (isPast(deadline)) {
					return BodyRead.failed(RequestOutcome.Reason.TIMEOUT);
				}
				if (bytes > maxBodyBytes) {
					return BodyRead.failed(RequestOutcome.Reason.TOO_LARGE);
				}
				if (content != null) {
					content.write(buffer, 0, read);
				}
			}
		}
		catch (IOException failure) {
			return BodyRead.failed(isPast(deadline) ? RequestOutcome.Reason.TIMEOUT : reasonOf(failure));
		}
		if (isPast(deadline)) {
			return BodyRead.failed(RequestOutcome.Reason.TIMEOUT);
		}
		return new BodyRead(null, content == null ? "" : content.toString(keptAs));
	}

	/** The charset of the header {@code Content-Type}; UTF-8 when the header has none or is incorrect. */
	private static Charset charsetOf(HttpHeaders headers) {
		try {
			MediaType mediaType = headers.getContentType();
			Charset charset = mediaType == null ? null : mediaType.getCharset();
			return charset == null ? StandardCharsets.UTF_8 : charset;
		}
		catch (IllegalArgumentException incorrect) {
			// A media type, a charset name or a charset that the JVM lacks; the exception is not kept.
			return StandardCharsets.UTF_8;
		}
	}

	private static Map<String, List<String>> headersOf(HttpHeaders headers) {
		Map<String, List<String>> byName = new LinkedHashMap<>();
		headers.forEach(byName::put);
		return byName;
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

	/**
	 * The result of the read of a body.
	 *
	 * @param failure the reason why the body did not come in full; {@code null} when it did
	 * @param text    the body as text; empty when the client keeps no body or the body did not come in full
	 */
	private record BodyRead(RequestOutcome.Reason failure, String text) {

		static BodyRead failed(RequestOutcome.Reason reason) {
			return new BodyRead(reason, "");
		}

		/** Only the failure: the text is the body, and a log line shows a record. */
		@Override
		public String toString() {
			return "BodyRead[failure=" + failure + "]";
		}

	}

}
