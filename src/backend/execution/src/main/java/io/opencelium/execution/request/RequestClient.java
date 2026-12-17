package io.opencelium.execution.request;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.SocketTimeoutException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLException;
import javax.net.ssl.TrustManager;

import org.apache.hc.client5.http.ConnectTimeoutException;
import org.apache.hc.client5.http.config.ConnectionConfig;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.apache.hc.client5.http.impl.classic.HttpClients;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManagerBuilder;
import org.apache.hc.client5.http.ssl.DefaultClientTlsStrategy;
import org.apache.hc.client5.http.ssl.HostnameVerificationPolicy;
import org.apache.hc.client5.http.ssl.NoopHostnameVerifier;
import org.apache.hc.core5.io.CloseMode;
import org.apache.hc.core5.util.Timeout;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.http.client.HttpComponentsClientHttpRequestFactory;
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
 * RestClient on Apache HttpClient, and it makes 1 HTTP client for each request, so that the limits and the TLS context
 * of a request never reach another request. The HTTP client retries no request, keeps no cookie, asks for no
 * compression and reads no proxy from the system properties of the JVM. A status code of an error is no exception: the
 * client reads the status code of each response, and it reads the body of a {@code 2XX} response to count its bytes.
 * <p>
 * The time limit covers the request, the full response, also the body, and the evaluation of the error conditions. A
 * timer closes the HTTP client of the request at the time limit, so that a blocked wait for the status, the headers or
 * the next byte of the body ends; the read timeout of each read of the socket is the time limit as well. The client
 * also checks the time limit after each read of the body, so that a body that comes in small parts ends at the time
 * limit too. The size limit counts the bytes of the body, with or without the header {@code Content-Length}; the
 * client reads 1 read buffer more than the limit at most. With {@link RequestLimits#tlsCertificateCheck()}
 * {@code false}, the TLS context of the HTTP client of the request accepts each certificate and the client does not
 * compare the certificate with the host name; no other HTTP client of the JVM is affected.
 * <p>
 * The client never closes the body of a response that it stops to read, because Apache HttpClient reads the rest of a
 * body at its close, without a size limit. The close of the HTTP client at the end of the send drops the connection
 * instead, without a read.
 * <p>
 * The client sends no byte of a request with a header name that is no token of HTTP or with a header value that has a
 * control character other than a tab, because a line break in a header starts another header. Apache HttpClient writes
 * a header name as it is.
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
 * a {@link ConnectTimeoutException} is {@link RequestOutcome.Reason#NO_CONNECTION}, because the connection was not
 * made. Each other {@link SocketTimeoutException} is {@link RequestOutcome.Reason#TIMEOUT}, an {@link SSLException} is
 * {@link RequestOutcome.Reason#TLS}, and each other failure of the connection is
 * {@link RequestOutcome.Reason#NO_CONNECTION}. A failure of the connection after the time limit is
 * {@link RequestOutcome.Reason#TIMEOUT}, because the timer closes the connection at the time limit. A failure that is no
 * failure of the connection, for example a header that the client refuses, is an {@link IllegalStateException} with the
 * name of the exception class and no cause.
 * <p>
 * The timer of the time limits is a collaborator that the constructor gives, so that a test controls its threads. The
 * closing of the bean stops the timer: a bean that implements {@link AutoCloseable} is closed by the container.
 */
@Component(RequestClient.BEAN_NAME)
public final class RequestClient implements AutoCloseable {

	/** The name of the bean, in the form of the name of {@link RequestBuilder}. */
	static final String BEAN_NAME = "executionRequestClient";

	/** The longest chain of causes that the client reads for the type of a failure. */
	private static final int MAX_CAUSES = 16;

	/** The size of the buffer for the read of a body, in bytes. */
	private static final int READ_BUFFER_BYTES = 8192;

	/** The time after which an idle thread of the timer ends; the timer starts a new one for the next request. */
	private static final long TIMER_IDLE_SECONDS = 60;

	/** The characters of a token of HTTP other than the letters and the digits. */
	private static final String TOKEN_SYMBOLS = "!#$%&'*+-.^_`|~";

	private final EvaluationThreads evaluationThreads;

	private final ScheduledExecutorService timer;

	/**
	 * The client of the application: its timer has 1 daemon platform thread {@code request-time-limit}, which ends when
	 * it is idle, and it removes the close of a request from its queue when the request ends before its time limit.
	 *
	 * @param evaluationThreads evaluates the error conditions of a response, with the time limit of the request
	 */
	@Autowired
	public RequestClient(EvaluationThreads evaluationThreads) {
		this(evaluationThreads, timeLimitTimer());
	}

	/**
	 * @param evaluationThreads evaluates the error conditions of a response, with the time limit of the request
	 * @param timer             closes the HTTP client of a request at its time limit; a cancelled close must leave its
	 *                          queue, so that the timer holds no HTTP client after its request
	 */
	public RequestClient(EvaluationThreads evaluationThreads, ScheduledExecutorService timer) {
		this.evaluationThreads = evaluationThreads;
		this.timer = timer;
	}

	private static ScheduledExecutorService timeLimitTimer() {
		ScheduledThreadPoolExecutor timer = new ScheduledThreadPoolExecutor(1,
				Thread.ofPlatform().name("request-time-limit").daemon().factory());
		timer.setRemoveOnCancelPolicy(true);
		timer.setKeepAliveTime(TIMER_IDLE_SECONDS, TimeUnit.SECONDS);
		timer.allowCoreThreadTimeOut(true);
		return timer;
	}

	/** Stops the timer; a request that runs then ends at its read timeout. */
	@Override
	public void close() {
		timer.shutdownNow();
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
		checkHeaders(request.headers());
		CloseableHttpClient httpClient = httpClientOf(limits);
		ScheduledFuture<?> closeAtTheTimeLimit = null;
		try {
			closeAtTheTimeLimit = timer.schedule(() -> httpClient.close(CloseMode.IMMEDIATE),
					deadline - System.nanoTime(), TimeUnit.NANOSECONDS);
			HttpComponentsClientHttpRequestFactory factory = new HttpComponentsClientHttpRequestFactory(httpClient);
			factory.setReadTimeout(limits.timeout());
			return exchange(RestClient.builder().requestFactory(factory).build(), request, limits, responses,
					deadline);
		}
		catch (RestClientException failure) {
			return new RequestOutcome(isPast(deadline) ? RequestOutcome.Reason.TIMEOUT : reasonOf(failure), null);
		}
		catch (RuntimeException failure) {
			// No cause: the text of the exception can hold the URL or a header value.
			throw new IllegalStateException(
					"The request failed with an exception of the class " + failure.getClass().getName() + ".");
		}
		finally {
			if (closeAtTheTimeLimit != null) {
				closeAtTheTimeLimit.cancel(false);
			}
			httpClient.close(CloseMode.IMMEDIATE);
		}
	}

	/**
	 * Sends the request as {@link #send(PreparedRequest, RequestLimits, List)} does, through the proxy unless the host
	 * of the request URL is a no-proxy host of the proxy. An {@code http} request goes to the proxy, and an
	 * {@code https} request goes through a tunnel of the proxy, with the TLS connection to the host of the request.
	 * With a proxy username, the first request to the proxy, also the {@code CONNECT} of a tunnel, has the proxy
	 * username and the proxy password; the external system never gets them. The time limit also limits the connection
	 * to the proxy. The client zeroes the bytes of the proxy password before it returns, also after a failure.
	 *
	 * @param request   the prepared request
	 * @param limits    the limits of the request
	 * @param responses the responses of the operation, each with its error conditions
	 * @param proxy     the proxy of the request
	 * @return the outcome of {@link #send(PreparedRequest, RequestLimits, List)}; the reason
	 *         {@link RequestOutcome.Reason#PROXY} without a status code when the client cannot connect to the proxy,
	 *         when the proxy answers {@code 407}, or when the proxy refuses the tunnel
	 * @throws IllegalStateException when the request fails in another way than a failure of the connection; the
	 *                               message has no part of the request
	 */
	public RequestOutcome send(PreparedRequest request, RequestLimits limits, List<Response> responses,
			RequestProxy proxy) {
		throw new UnsupportedOperationException("Not implemented yet.");
	}

	/**
	 * The HTTP client of 1 request. Its connection attempt ends a little before the time limit, so that an attempt that
	 * gets no answer ends with the failure of the connection, and not with the end of the time limit of the request.
	 * With the TLS certificate check, it uses the default TLS context of the JVM, which each request shares. Without the
	 * check, its TLS context accepts each certificate, and it compares no certificate with the host name.
	 */
	private static CloseableHttpClient httpClientOf(RequestLimits limits) {
		Duration timeLimit = limits.timeout();
		PoolingHttpClientConnectionManagerBuilder connections = PoolingHttpClientConnectionManagerBuilder.create()
			.setDefaultConnectionConfig(ConnectionConfig.custom()
				.setConnectTimeout(Timeout.of(timeLimit.minus(timeLimit.dividedBy(10))))
				.setSocketTimeout(Timeout.of(timeLimit))
				.build());
		connections.setTlsSocketStrategy(limits.tlsCertificateCheck() ? new DefaultClientTlsStrategy(defaultContext())
				: new DefaultClientTlsStrategy(acceptingEachCertificate(), HostnameVerificationPolicy.CLIENT,
						NoopHostnameVerifier.INSTANCE));
		return HttpClients.custom()
			.setConnectionManager(connections.build())
			.disableRedirectHandling()
			.disableAutomaticRetries()
			.disableCookieManagement()
			.disableContentCompression()
			.disableAuthCaching()
			.build();
	}

	/** The default TLS context of the JVM, with its trust store. */
	private static SSLContext defaultContext() {
		try {
			return SSLContext.getDefault();
		}
		catch (NoSuchAlgorithmException failure) {
			throw new IllegalStateException("The default TLS context of the JVM does not start.", failure);
		}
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
	 * Refuses a header name that is no token of HTTP, a header value with a control character other than a tab or with a
	 * character outside ISO-8859-1, and a header without a name or a value. The exception names no header, because a
	 * header value can be a credential.
	 *
	 * @throws IllegalStateException when a header is not valid
	 */
	private static void checkHeaders(Map<String, String> headers) {
		headers.forEach((name, value) -> {
			if (!isToken(name) || !isFieldValue(value)) {
				throw new IllegalStateException("The request has a header name or a header value that is not valid.");
			}
		});
	}

	private static boolean isToken(String name) {
		if (name == null || name.isEmpty()) {
			return false;
		}
		for (int i = 0; i < name.length(); i++) {
			char c = name.charAt(i);
			boolean letterOrDigit = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9');
			if (!letterOrDigit && TOKEN_SYMBOLS.indexOf(c) < 0) {
				return false;
			}
		}
		return true;
	}

	private static boolean isFieldValue(String value) {
		if (value == null) {
			return false;
		}
		for (int i = 0; i < value.length(); i++) {
			char c = value.charAt(i);
			if (c != '\t' && (c < 0x20 || c == 0x7F || c > 0xFF)) {
				return false;
			}
		}
		return true;
	}

	/**
	 * Sends the request and reads the response in the callback. Neither RestClient nor the callback closes the response
	 * or its body, because that close reads the rest of the body without a size limit; the close of the HTTP client in
	 * {@link #send(PreparedRequest, RequestLimits, List)} drops the connection.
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
		int statusCode = response.getStatusCode().value();
		boolean success = statusCode >= 200 && statusCode < 300;
		if (!success) {
			return new RequestOutcome(RequestOutcome.Reason.STATUS_CODE, statusCode);
		}
		Charset keptAs = ResponsePath.needsBody(responses, statusCode) ? charsetOf(response.getHeaders()) : null;
		BodyRead read = read(response.getBody(), maxBodyBytes, deadline, keptAs);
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
			// Before the timeout of a socket: the timeout of a connection attempt is a sub-type of it.
			if (cause instanceof ConnectTimeoutException) {
				return RequestOutcome.Reason.NO_CONNECTION;
			}
			if (cause instanceof SocketTimeoutException) {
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
