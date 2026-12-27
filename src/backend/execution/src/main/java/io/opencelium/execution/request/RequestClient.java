package io.opencelium.execution.request;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.ConnectException;
import java.net.NoRouteToHostException;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.UnknownHostException;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.stream.Stream;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLException;
import javax.net.ssl.TrustManager;

import org.apache.hc.client5.http.ConnectTimeoutException;
import org.apache.hc.client5.http.auth.UsernamePasswordCredentials;
import org.apache.hc.client5.http.classic.HttpClient;
import org.apache.hc.client5.http.classic.methods.HttpUriRequestBase;
import org.apache.hc.client5.http.config.ConnectionConfig;
import org.apache.hc.client5.http.impl.auth.BasicAuthCache;
import org.apache.hc.client5.http.impl.auth.BasicScheme;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.apache.hc.client5.http.impl.classic.HttpClientBuilder;
import org.apache.hc.client5.http.impl.classic.HttpClients;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManagerBuilder;
import org.apache.hc.client5.http.protocol.HttpClientContext;
import org.apache.hc.client5.http.ssl.DefaultClientTlsStrategy;
import org.apache.hc.client5.http.ssl.HostnameVerificationPolicy;
import org.apache.hc.client5.http.ssl.NoopHostnameVerifier;
import org.apache.hc.core5.http.ClassicHttpRequest;
import org.apache.hc.core5.http.HttpHost;
import org.apache.hc.core5.io.CloseMode;
import org.apache.hc.core5.util.Timeout;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.StreamingHttpOutputMessage;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.http.client.HttpComponentsClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import io.opencelium.common.invoker.Response;
import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.path.InvokerPath;
import io.opencelium.execution.path.PathSource;
import io.opencelium.execution.path.PathTimeLimitException;
import io.opencelium.execution.path.ReceivedResponse;
import io.opencelium.execution.path.ResponsePath;

/**
 * Sends 1 prepared request with the limits of 1 request, follows no redirect, and gives the outcome. It uses Spring
 * RestClient on Apache HttpClient, and it makes 1 HTTP client for each request, so that the limits and the TLS context
 * of a request never reach another request. The HTTP client retries no request, keeps no cookie, asks for no
 * compression and reads no proxy from the system properties of the JVM: a request goes through a proxy only when the
 * caller gives a {@link RequestProxy}. A status code of an error is no exception: the client reads the status code of
 * each response, and it reads the body of a {@code 2XX} response at least to count its bytes.
 * <p>
 * The client has 2 kinds of operations. Each {@code send} gives a {@link RequestOutcome}, which has no header and no body
 * of the response. Only {@link #sendForFullResponse} gives the full response, for the last request of a node. The 2 kinds
 * use the same HTTP client, limits, proxy and reasons.
 * <p>
 * The time limit covers the request, the full response, also the body, and the evaluation of the error conditions. A
 * timer closes the HTTP client of the request at the time limit, so that a blocked wait for the status, the headers or
 * the next byte of the body ends; the read timeout of each read of the socket is the time limit as well. The client
 * also checks the time limit after each read of the body, so that a body that comes in small parts ends at the time
 * limit too. The size limit counts the bytes of the body, with or without the header {@code Content-Length}; the client
 * reads 1 read buffer more than the limit at most. A body that an error condition or a value path reads can have a
 * smaller limit, {@link HeldSizes#readResponseBytes()}, because only such a body stays in the memory. With
 * {@link RequestLimits#tlsCertificateCheck()} {@code false}, the TLS context of the HTTP client of the request accepts
 * each certificate and the client does not compare the certificate with the host name; no other HTTP client of the JVM
 * is affected.
 * <p>
 * The client never closes the body of a response that it stops to read, because Apache HttpClient reads the rest of a
 * body at its close, without a size limit. The close of the HTTP client at the end of the send drops the connection
 * instead, without a read.
 * <p>
 * The client sends no byte of a request with a header name that is no token of HTTP or with a header value that has a
 * control character other than a tab, because a line break in a header starts another header. Apache HttpClient writes
 * a header name as it is. The same applies to a method that {@link RequestHeaders#isPermittedMethod} does not accept: a
 * text that is no token of HTTP, {@code CONNECT} and {@code TRACE}. Each other method goes out as it is, also one that
 * HTTP does not define, and in the same case of the letters.
 * <p>
 * The header {@code Content-Type} goes out as it is, and the client never reads it, so a text that is no media type is no
 * failure. The client gives the bytes of the body to the HTTP client as a stream with their number: a request with a body
 * has the header {@code Content-Length} and never a {@code Transfer-Encoding}.
 * <p>
 * A {@code send} keeps the body of a {@code 2XX} response, up to the smaller of the 2 limits, only when an error
 * condition of the response of the operation that applies to the status code reads the body: it has a path
 * {@code body.$} or a {@code contains} without a path, or when a value path of the caller reads the body. The client
 * decodes the kept body with the charset of the header {@code Content-Type}, else with UTF-8. Without such an error
 * condition and without such a value path it keeps no byte of the body. An error condition or a value path that reads
 * only the headers needs no body.
 * <p>
 * A caller can ask for the text of value paths, for example the paths of the step references of an authentication step.
 * The client reads them after the error conditions, only for a {@code 2XX} response with a complete body to which no
 * error condition applies, with the time limit of the request and the memory limit of a path. The text of a path is the
 * first value that it finds that is a text, a number, {@code true} or {@code false}, or the cookies of
 * {@code header.$.cookies}. A path that finds no such value gives {@link RequestOutcome.Reason#NO_VALUE}, and so do
 * texts with more characters together than {@link HeldSizes#valueCharacters()}. The texts of the value paths are
 * the only parts of a response that the outcome holds.
 * A caller can also ask for optional paths, for example the path of the lifetime of a step item: the client reads them
 * with the same limits and the same rules for the text, but an optional path that finds no such value gives no reason
 * and no text, and the other texts stay.
 * <p>
 * The reason follows the first row of the order of {@link RequestOutcome.Reason} that applies. Thus the status code of
 * a response outside {@code 2XX} gives {@link RequestOutcome.Reason#STATUS_CODE} before a slow body and before a large
 * body. A {@code send} reads no body of such a response, and {@link #sendForFullResponse} reads it and gives the response
 * when the body came in full, but not when a proxy with proxy credentials can be its author. A body that does not come in
 * full in the time limit or is too large gives its reason before the error conditions, which the client examines only for a
 * complete body. An evaluation of the error conditions that does not end in the time limit gives
 * {@link RequestOutcome.Reason#TIMEOUT}.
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
 * A request through a proxy has 2 more sources of the reason {@link RequestOutcome.Reason#PROXY}, and its outcome has
 * no status code, also when the status line of the proxy came, because the status code of an outcome belongs to the
 * external system. The client connects only to the proxy, so a failure to make the connection, which includes an
 * unknown host name of the proxy and a connection attempt that ends at its time limit, is a failure of the proxy. An
 * answer of the proxy that is not an answer of the external system is the second source: the status code 407 of an
 * {@code http} request, and each answer to the {@code CONNECT} of a tunnel that does not open it. A status code that
 * the external system gives, for example a 502 through an {@code http} proxy or a 407 inside a tunnel, keeps its
 * reason, and so does a TLS failure with the external system inside a tunnel. A proxy that never answers ends at the
 * time limit with {@link RequestOutcome.Reason#TIMEOUT}.
 * <p>
 * The proxy username and the proxy password go to the proxy only. The client puts them into the header
 * {@code Proxy-Authorization} of the first request to the proxy, also of the first {@code CONNECT}, without a
 * challenge of the proxy; it keeps them in the authentication cache of the context of 1 request, which no later
 * request shares, and it gives no credentials to an authentication challenge of the external system. The client zeroes
 * the bytes of the proxy password and the characters that it made from them before it returns, also after a failure
 * and also for a request that goes without the proxy. The basic authentication makes a text of the credentials for the
 * header, which the client cannot zero.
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

	/** The status code of a proxy that wants the proxy username and the proxy password. */
	private static final int PROXY_AUTHENTICATION_REQUIRED = 407;

	/**
	 * The name of the attribute of the context that an HTTP client with a proxy sets when its request is past the
	 * connection to the host, so when the proxy has opened the tunnel of an {@code https} request.
	 */
	private static final String REACHED_THE_HOST = "opencelium.request-reached-the-host";

	/** The size of the buffer for the read of a body, in bytes. */
	private static final int READ_BUFFER_BYTES = 8192;

	/** The time after which an idle thread of the timer ends; the timer starts a new one for the next request. */
	private static final long TIMER_IDLE_SECONDS = 60;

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
		return send(request, limits, responses, List.of());
	}

	/**
	 * Sends the request as {@link #send(PreparedRequest, RequestLimits, List)} does, through the proxy unless the host
	 * of the request URL is a no-proxy host of the proxy. An {@code http} request goes to the proxy, and an
	 * {@code https} request goes through a tunnel of the proxy, with the TLS connection to the host of the request.
	 * With a proxy username, the first request to the proxy, also the {@code CONNECT} of a tunnel, has the proxy
	 * username and the proxy password; the external system never gets them. The time limit also limits the connection
	 * to the proxy. The client zeroes the bytes of the proxy password before it returns, also after a failure and also
	 * when the request goes without the proxy.
	 *
	 * @param request   the prepared request
	 * @param limits    the limits of the request
	 * @param responses the responses of the operation, each with its error conditions
	 * @param proxy     the proxy of the request
	 * @return the outcome of {@link #send(PreparedRequest, RequestLimits, List)}; the reason
	 *         {@link RequestOutcome.Reason#PROXY} without a status code when the client cannot connect to the proxy,
	 *         when the proxy answers {@code 407} to an {@code http} request, or when the proxy does not open the tunnel
	 *         of an {@code https} request, also when the status line of the proxy came
	 * @throws IllegalStateException when the request fails in another way than a failure of the connection; the
	 *                               message has no part of the request
	 */
	public RequestOutcome send(PreparedRequest request, RequestLimits limits, List<Response> responses,
			RequestProxy proxy) {
		return send(request, limits, responses, proxy, List.of());
	}

	/**
	 * Sends the request as {@link #send(PreparedRequest, RequestLimits, List)} does, and gives the text that each value
	 * path finds in a {@code 2XX} response whose body came in full and to which no error condition applies. The client
	 * keeps the body for a value path {@code body.$}, also without an error condition that reads it. It evaluates the
	 * value paths after the error conditions, with the time limit of the request and the memory limit of a path. A
	 * number, {@code true} and {@code false} give their JSON text.
	 *
	 * @param request    the prepared request
	 * @param limits     the limits of the request
	 * @param responses  the responses of the operation, each with its error conditions
	 * @param valuePaths the paths whose texts the caller needs, for example the paths of the step references of an
	 *                   authentication step
	 * @return the outcome of {@link #send(PreparedRequest, RequestLimits, List)} with the text of each value path; the
	 *         reason {@link RequestOutcome.Reason#NO_VALUE} with the status code when a value path finds no text,
	 *         number, {@code true} or {@code false}, or when the texts are above the limit of the characters; no value
	 *         for a failed request
	 * @throws IllegalStateException when the request fails in another way than a failure of the connection; the
	 *                               message has no part of the request
	 */
	public RequestOutcome send(PreparedRequest request, RequestLimits limits, List<Response> responses,
			List<InvokerPath> valuePaths) {
		return send(request, limits, responses, valuePaths, List.of());
	}

	/**
	 * Sends the request as {@link #send(PreparedRequest, RequestLimits, List, List)} does, and also gives the text of
	 * each optional path that finds a text, a number, {@code true} or {@code false}. An optional path that finds no such
	 * value gives no reason: its text is not in the outcome, and the outcome has the other texts.
	 *
	 * @param request       the prepared request
	 * @param limits        the limits of the request
	 * @param responses     the responses of the operation, each with its error conditions
	 * @param valuePaths    the paths whose texts the caller needs
	 * @param optionalPaths the paths whose texts the caller uses when they exist, for example the path of the lifetime
	 *                      of a step item
	 * @return the outcome of {@link #send(PreparedRequest, RequestLimits, List, List)} with the text of each optional
	 *         path that finds one
	 * @throws IllegalStateException when the request fails in another way than a failure of the connection; the
	 *                               message has no part of the request
	 */
	public RequestOutcome send(PreparedRequest request, RequestLimits limits, List<Response> responses,
			List<InvokerPath> valuePaths, List<InvokerPath> optionalPaths) {
		return execute(request, limits, null, readerOf(limits, responses, valuePaths, optionalPaths));
	}

	/**
	 * Sends the request through the proxy as {@link #send(PreparedRequest, RequestLimits, List, RequestProxy)} does,
	 * and gives the text of each value path as {@link #send(PreparedRequest, RequestLimits, List, List)} does. The
	 * client zeroes the bytes of the proxy password before it returns.
	 *
	 * @param request    the prepared request
	 * @param limits     the limits of the request
	 * @param responses  the responses of the operation, each with its error conditions
	 * @param proxy      the proxy of the request
	 * @param valuePaths the paths whose texts the caller needs
	 * @return the outcome of {@link #send(PreparedRequest, RequestLimits, List, RequestProxy)} with the text of each
	 *         value path, or the reason {@link RequestOutcome.Reason#NO_VALUE}
	 * @throws IllegalStateException when the request fails in another way than a failure of the connection; the
	 *                               message has no part of the request
	 */
	public RequestOutcome send(PreparedRequest request, RequestLimits limits, List<Response> responses,
			RequestProxy proxy, List<InvokerPath> valuePaths) {
		return send(request, limits, responses, proxy, valuePaths, List.of());
	}

	/**
	 * Sends the request through the proxy as {@link #send(PreparedRequest, RequestLimits, List, RequestProxy, List)}
	 * does, and gives the text of each optional path as {@link #send(PreparedRequest, RequestLimits, List, List, List)}
	 * does. The client zeroes the bytes of the proxy password before it returns.
	 *
	 * @param request       the prepared request
	 * @param limits        the limits of the request
	 * @param responses     the responses of the operation, each with its error conditions
	 * @param proxy         the proxy of the request
	 * @param valuePaths    the paths whose texts the caller needs
	 * @param optionalPaths the paths whose texts the caller uses when they exist
	 * @return the outcome of {@link #send(PreparedRequest, RequestLimits, List, RequestProxy, List)} with the text of
	 *         each optional path that finds one
	 * @throws IllegalStateException when the request fails in another way than a failure of the connection; the
	 *                               message has no part of the request
	 */
	public RequestOutcome send(PreparedRequest request, RequestLimits limits, List<Response> responses,
			RequestProxy proxy, List<InvokerPath> valuePaths, List<InvokerPath> optionalPaths) {
		Objects.requireNonNull(proxy, "The request has no proxy.");
		return executeWith(proxy, request, limits, readerOf(limits, responses, valuePaths, optionalPaths));
	}

	/**
	 * Sends the request and gives the full response of the external system, for each status code. It examines no error
	 * condition. The limits, the proxy, the reasons and their order are the ones of the other operations. The client
	 * zeroes the bytes of the proxy password before it returns.
	 *
	 * @param request the prepared request
	 * @param limits  the limits of the request
	 * @param proxy   the proxy of the request; empty for a request without a proxy
	 * @return the full response, or the reason of the failed request. A status code outside {@code 2XX} gives the reason
	 *         {@link RequestOutcome.Reason#STATUS_CODE} also when its body does not come in full, for any reason: the
	 *         time limit, the size limit or a connection that breaks. The response is there only with a body that came
	 *         in full. It is also not there for a status code outside {@code 2XX} to an {@code http} request with proxy
	 *         credentials, because the proxy can write such a response itself and repeat the credentials in it.
	 * @throws IllegalStateException when the request fails in another way than a failure of the connection; the
	 *                               message has no part of the request
	 */
	public FullOutcome sendForFullResponse(PreparedRequest request, RequestLimits limits,
			Optional<RequestProxy> proxy) {
		ResponseReader<FullOutcome> reader = new ResponseReader<>(reason -> new FullOutcome(reason, null, null),
				(response, deadline, proxyGotCredentials) -> fullOutcomeOf(response, limits.maxResponseBodyBytes(), deadline,
						proxyGotCredentials));
		return proxy.isPresent() ? executeWith(proxy.get(), request, limits, reader)
				: execute(request, limits, null, reader);
	}

	/** The reader of each {@code send}: its outcome has no header and no body of the response. */
	private ResponseReader<RequestOutcome> readerOf(RequestLimits limits, List<Response> responses,
			List<InvokerPath> valuePaths, List<InvokerPath> optionalPaths) {
		return new ResponseReader<>(reason -> new RequestOutcome(reason, null),
				(response, deadline, _) -> outcomeOf(response, limits, responses, valuePaths, optionalPaths, deadline));
	}

	/**
	 * Sends the request through the proxy, or without it for a no-proxy host, and zeroes the bytes and the characters of
	 * the proxy password after the send.
	 */
	private <T> T executeWith(RequestProxy proxy, PreparedRequest request, RequestLimits limits,
			ResponseReader<T> reader) {
		char[] password = null;
		try {
			if (ProxyAddress.bypasses(request.uri().getHost(), proxy.noProxyHosts())) {
				return execute(request, limits, null, reader);
			}
			if (proxy.username() != null) {
				password = charsOf(proxy.password());
			}
			HttpHost host = new HttpHost("http", proxy.address().host(), proxy.address().port());
			return execute(request, limits, new ProxyRoute(host, proxy.username(), password), reader);
		}
		finally {
			if (password != null) {
				Arrays.fill(password, '\0');
			}
			if (proxy.password() != null) {
				Arrays.fill(proxy.password(), (byte) 0);
			}
		}
	}

	/**
	 * Sends the request, through the proxy of the route when it has one, and gives the outcome of the reader. The context
	 * of the request holds the proxy credentials, so no other request gets them.
	 *
	 * @param proxy the proxy of the request; {@code null} for a request without a proxy
	 */
	private <T> T execute(PreparedRequest request, RequestLimits limits, ProxyRoute proxy, ResponseReader<T> reader) {
		long deadline = System.nanoTime() + limits.timeout().toNanos();
		RequestHeaders.check(request);
		CloseableHttpClient httpClient = httpClientOf(limits, proxy);
		ScheduledFuture<?> closeAtTheTimeLimit = null;
		try {
			closeAtTheTimeLimit = timer.schedule(() -> httpClient.close(CloseMode.IMMEDIATE),
					deadline - System.nanoTime(), TimeUnit.NANOSECONDS);
			HttpClientContext context = contextOf(proxy);
			HttpComponentsClientHttpRequestFactory factory = new EachMethodRequestFactory(httpClient);
			factory.setReadTimeout(limits.timeout());
			factory.setHttpContextFactory((method, uri) -> context);
			return exchange(RestClient.builder().requestFactory(factory).build(), request, reader, deadline,
					proxy, context);
		}
		catch (RestClientException failure) {
			return reader.withoutResponse()
				.apply(isPast(deadline) ? RequestOutcome.Reason.TIMEOUT : reasonOf(failure, proxy != null));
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
	 * The characters of the proxy password, 1 for each character of its UTF-8 bytes. The intermediate buffer of the
	 * decoder is zeroed; the caller zeroes the characters.
	 *
	 * @param password the proxy password; {@code null} for a proxy username without a proxy password
	 */
	private static char[] charsOf(byte[] password) {
		if (password == null) {
			return new char[0];
		}
		CharBuffer decoded = StandardCharsets.UTF_8.decode(ByteBuffer.wrap(password));
		char[] characters = new char[decoded.remaining()];
		decoded.get(characters);
		Arrays.fill(decoded.array(), '\0');
		return characters;
	}

	/**
	 * The context of 1 request. For a proxy with a proxy username, its authentication cache holds the basic
	 * authentication of that proxy, so that the first request to the proxy, also the {@code CONNECT} of a tunnel, has
	 * the header {@code Proxy-Authorization}. The cache is for the proxy host alone, and the context has no credentials
	 * provider, so an authentication challenge of the external system gets no credentials.
	 */
	private static HttpClientContext contextOf(ProxyRoute proxy) {
		HttpClientContext context = HttpClientContext.create();
		if (proxy != null && proxy.authenticates()) {
			BasicScheme basic = new BasicScheme();
			basic.initPreemptive(new UsernamePasswordCredentials(proxy.username(), proxy.password()));
			BasicAuthCache cache = new BasicAuthCache();
			cache.put(proxy.host(), basic);
			context.setAuthCache(cache);
		}
		return context;
	}

	/**
	 * The HTTP client of 1 request. Its connection attempt ends a little before the time limit, so that an attempt that
	 * gets no answer ends with the failure of the connection, and not with the end of the time limit of the request.
	 * With the TLS certificate check, it uses the default TLS context of the JVM, which each request shares. Without the
	 * check, its TLS context accepts each certificate, and it compares no certificate with the host name. With a proxy
	 * it sends each request to that proxy, it never reads a proxy from the JVM, and it marks the context when the
	 * request is past the connection step, so that the answer of a proxy that does not open a tunnel is told from an
	 * answer of the host. The client caches no authentication, except for a proxy with a proxy username: it must read
	 * the authentication cache of the context to send the proxy credentials with the first request.
	 */
	private static CloseableHttpClient httpClientOf(RequestLimits limits, ProxyRoute proxy) {
		Duration timeLimit = limits.timeout();
		PoolingHttpClientConnectionManagerBuilder connections = PoolingHttpClientConnectionManagerBuilder.create()
			.setDefaultConnectionConfig(ConnectionConfig.custom()
				.setConnectTimeout(Timeout.of(timeLimit.minus(timeLimit.dividedBy(10))))
				.setSocketTimeout(Timeout.of(timeLimit))
				.build());
		connections.setTlsSocketStrategy(limits.tlsCertificateCheck() ? new DefaultClientTlsStrategy(defaultContext())
				: new DefaultClientTlsStrategy(acceptingEachCertificate(), HostnameVerificationPolicy.CLIENT,
						NoopHostnameVerifier.INSTANCE));
		HttpClientBuilder client = HttpClients.custom()
			.setConnectionManager(connections.build())
			.disableRedirectHandling()
			.disableAutomaticRetries()
			.disableCookieManagement()
			.disableContentCompression();
		if (proxy != null) {
			client.setProxy(proxy.host()).addExecInterceptorLast(REACHED_THE_HOST, (request, scope, chain) -> {
				scope.clientContext.setAttribute(REACHED_THE_HOST, Boolean.TRUE);
				return chain.proceed(request, scope);
			});
		}
		if (proxy == null || !proxy.authenticates()) {
			client.disableAuthCaching();
		}
		return client.build();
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
	 * Sends the request and reads the response in the callback. Neither RestClient nor the callback closes the response
	 * or its body, because that close reads the rest of the body without a size limit; the close of the HTTP client in
	 * {@link #execute} drops the connection.
	 * <p>
	 * RestClient reads the header {@code Content-Type} of a request whose body is a byte array, and it sends no request
	 * when it cannot read the header. It does not read the header for a body that writes itself. It does not count the
	 * bytes of such a body either, so the request gets their number here.
	 *
	 * @param reader  reads each response of the external system, and never an answer that surely comes from the proxy
	 * @param proxy   the proxy of the request; {@code null} for a request without a proxy
	 * @param context the context of the request, which the HTTP client of the request uses
	 */
	private static <T> T exchange(RestClient client, PreparedRequest request, ResponseReader<T> reader, long deadline,
			ProxyRoute proxy, HttpClientContext context) {
		RestClient.RequestBodySpec spec = client.method(HttpMethod.valueOf(request.method()))
			.uri(request.uri())
			.headers(headers -> request.headers().forEach(headers::set));
		if (request.body() != null) {
			byte[] body = request.body().getBytes(StandardCharsets.UTF_8);
			spec = spec.headers(headers -> headers.setContentLength(body.length)).body(new BodyBytes(body));
		}
		boolean tunnel = "https".equalsIgnoreCase(request.uri().getScheme());
		return spec.exchange((clientRequest, response) -> {
			if (proxy != null && answeredByTheProxy(response.getStatusCode().value(), tunnel, context)) {
				return reader.withoutResponse().apply(RequestOutcome.Reason.PROXY);
			}
			boolean proxyGotCredentials = proxy != null && proxy.authenticates() && !tunnel;
			return reader.ofResponse().read(response, deadline, proxyGotCredentials);
		}, false);
	}

	/**
	 * Whether the response is an answer of the proxy and not of the external system. An {@code http} request has its
	 * answer from the proxy when the status code is 407. An {@code https} request goes through a tunnel: the HTTP client
	 * gives the answer of the proxy to the {@code CONNECT} as the response when the proxy does not open the tunnel, and
	 * then the request never reached the host. Every response inside a tunnel is a response of the external system,
	 * also a 407.
	 */
	private static boolean answeredByTheProxy(int statusCode, boolean tunnel, HttpClientContext context) {
		if (!tunnel) {
			return statusCode == PROXY_AUTHENTICATION_REQUIRED;
		}
		return context.getAttribute(REACHED_THE_HOST) == null;
	}

	/**
	 * The outcome of the response: the body of a {@code 2XX} response is read, and the body of another one is not. The
	 * error conditions come next, for a body that was read in full, and the value paths come last, when no error
	 * condition applies.
	 */
	private RequestOutcome outcomeOf(ClientHttpResponse response, RequestLimits limits, List<Response> responses,
			List<InvokerPath> valuePaths, List<InvokerPath> optionalPaths, long deadline) throws IOException {
		int statusCode = response.getStatusCode().value();
		if (!isSuccess(statusCode)) {
			return new RequestOutcome(RequestOutcome.Reason.STATUS_CODE, statusCode);
		}
		boolean readsBody = ResponsePath.needsBody(responses, statusCode)
				|| Stream.concat(valuePaths.stream(), optionalPaths.stream())
					.anyMatch(path -> path.source() == PathSource.BODY);
		Charset keptAs = readsBody ? charsetOf(response.getHeaders()) : null;
		long maxBodyBytes = readsBody ? Math.min(limits.maxResponseBodyBytes(), limits.held().readResponseBytes())
				: limits.maxResponseBodyBytes();
		BodyRead read = read(response.getBody(), maxBodyBytes, deadline, keptAs);
		if (read.failure() != null) {
			return new RequestOutcome(read.failure(), statusCode);
		}
		ReceivedResponse received = new ReceivedResponse(statusCode, headersOf(response.getHeaders()), read.text());
		try {
			if (evaluationThreads.errorConditionApplies(responses, received, deadline)) {
				return new RequestOutcome(RequestOutcome.Reason.ERROR_CONDITION, statusCode);
			}
			Optional<Map<InvokerPath, String>> values = evaluationThreads.valueTexts(valuePaths, optionalPaths, received,
					limits.held().valueCharacters(), deadline);
			return values.map(found -> new RequestOutcome(null, statusCode, found))
				.orElseGet(() -> new RequestOutcome(RequestOutcome.Reason.NO_VALUE, statusCode));
		}
		catch (PathTimeLimitException timeLimitEnded) {
			return new RequestOutcome(RequestOutcome.Reason.TIMEOUT, statusCode);
		}
	}

	/**
	 * The outcome with the full response: the body is read for each status code, with the 1 exception below. A status code
	 * outside {@code 2XX} is the reason also when its body does not come in full.
	 * <p>
	 * Nobody can tell who wrote a status code outside {@code 2XX} to an {@code http} request through a proxy. A page of the
	 * proxy can repeat the headers of the request, also the one with the proxy credentials. So with such credentials, the
	 * client reads no part of the response.
	 */
	private static FullOutcome fullOutcomeOf(ClientHttpResponse response, long maxBodyBytes, long deadline,
			boolean proxyGotCredentials) throws IOException {
		int statusCode = response.getStatusCode().value();
		if (proxyGotCredentials && !isSuccess(statusCode)) {
			return new FullOutcome(RequestOutcome.Reason.STATUS_CODE, statusCode, null);
		}
		BodyRead read = read(response.getBody(), maxBodyBytes, deadline, charsetOf(response.getHeaders()));
		RequestOutcome.Reason reason = isSuccess(statusCode) ? read.failure() : RequestOutcome.Reason.STATUS_CODE;
		if (read.failure() != null) {
			return new FullOutcome(reason, statusCode, null);
		}
		return new FullOutcome(reason, statusCode,
				new ReceivedResponse(statusCode, headersOf(response.getHeaders()), read.text()), read.bytes());
	}

	private static boolean isSuccess(int statusCode) {
		return statusCode >= 200 && statusCode < 300;
	}

	/**
	 * Reads the body to its end or to the first read over the size limit. The result holds the body as text, decoded
	 * with the charset, only when the charset is given; else the client keeps no byte of the body, and the text is
	 * empty. A failure of the read after the time limit is the end of the time limit: it comes from the close of the
	 * body at the time limit. A failure before the time limit, for example a connection that breaks in the body, is a
	 * failure of the connection with the status code of the response.
	 *
	 * @param keptAs the charset to decode the body with; {@code null} when the caller reads no part of the body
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
		return new BodyRead(null, content == null ? "" : content.toString(keptAs), bytes);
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
		return reasonOf(failure, false);
	}

	/**
	 * The reason by the type of the first cause that has a type of its own; else the connection failed. A request
	 * through a proxy connects only to the proxy, so a failure to make the connection is the reason
	 * {@link RequestOutcome.Reason#PROXY}: a refused connection, a connection attempt that times out, a host that has
	 * no route, and a host name that no DNS server knows.
	 */
	private static RequestOutcome.Reason reasonOf(Throwable failure, boolean throughProxy) {
		Throwable cause = failure;
		for (int depth = 0; cause != null && depth < MAX_CAUSES; depth++) {
			if (throughProxy && isFailureToConnect(cause)) {
				return RequestOutcome.Reason.PROXY;
			}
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

	private static boolean isFailureToConnect(Throwable cause) {
		return cause instanceof ConnectException || cause instanceof ConnectTimeoutException
				|| cause instanceof NoRouteToHostException || cause instanceof UnknownHostException;
	}

	/**
	 * Makes a request with each method, as the caller gives it. The factory of Spring makes a request only with 8 methods,
	 * in upper case.
	 */
	private static final class EachMethodRequestFactory extends HttpComponentsClientHttpRequestFactory {

		EachMethodRequestFactory(HttpClient httpClient) {
			super(httpClient);
		}

		@Override
		protected ClassicHttpRequest createHttpUriRequest(HttpMethod method, URI uri) {
			return new HttpUriRequestBase(method.name(), uri);
		}

	}

	/**
	 * A request body that writes itself.
	 *
	 * @param bytes the body in UTF-8
	 */
	private record BodyBytes(byte[] bytes) implements StreamingHttpOutputMessage.Body {

		@Override
		public void writeTo(OutputStream request) throws IOException {
			request.write(bytes);
		}

		/** The HTTP client can write the bytes again, for example after a proxy asks for its credentials. */
		@Override
		public boolean repeatable() {
			return true;
		}

		/** Only the size: the body can hold a credential, and a log line shows a record. */
		@Override
		public String toString() {
			return "BodyBytes[size=" + bytes.length + "]";
		}

	}

	/**
	 * The proxy that 1 request goes to, with the proxy credentials as the HTTP client needs them.
	 *
	 * @param host     the proxy
	 * @param username the proxy username; {@code null} for a proxy without proxy authentication
	 * @param password the characters of the proxy password; empty for a proxy username without a proxy password;
	 *                 {@code null} without a proxy username. The caller zeroes them after the request
	 */
	private record ProxyRoute(HttpHost host, String username, char[] password) {

		boolean authenticates() {
			return username != null;
		}

		/** Without the proxy, the proxy username and the proxy password: a log line shows a record. */
		@Override
		public String toString() {
			return "ProxyRoute[authenticates=" + authenticates() + "]";
		}

	}

	/**
	 * Makes the outcome of 1 operation of the client. The operations differ only in this part of the send.
	 *
	 * @param <T>             the outcome
	 * @param withoutResponse gives the outcome of a request without a response of the external system, by its reason
	 * @param ofResponse      gives the outcome of a response of the external system
	 */
	private record ResponseReader<T>(Function<RequestOutcome.Reason, T> withoutResponse, ResponseRead<T> ofResponse) {

	}

	/** The read of 1 response. */
	@FunctionalInterface
	private interface ResponseRead<T> {

		/**
		 * @param deadline            the end of the time limit as a value of {@link System#nanoTime()}
		 * @param proxyGotCredentials {@code true} when a proxy got its credentials in the headers of this request, so that a
		 *                            page of the proxy can repeat them. {@code false} for a request in a tunnel, which has
		 *                            no such header.
		 */
		T read(ClientHttpResponse response, long deadline, boolean proxyGotCredentials) throws IOException;

	}

	/**
	 * The result of the read of a body.
	 *
	 * @param failure the reason why the body did not come in full; {@code null} when it did
	 * @param text    the body as text; empty when the client keeps no body or the body did not come in full
	 * @param bytes   the number of the bytes of the body, also when the client keeps none; 0 when it did not come in full
	 */
	private record BodyRead(RequestOutcome.Reason failure, String text, long bytes) {

		static BodyRead failed(RequestOutcome.Reason reason) {
			return new BodyRead(reason, "", 0);
		}

		/** Only the failure: the text is the body, and a log line shows a record. */
		@Override
		public String toString() {
			return "BodyRead[failure=" + failure + "]";
		}

	}

}
