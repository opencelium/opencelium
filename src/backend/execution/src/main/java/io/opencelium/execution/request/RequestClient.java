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
import java.util.Optional;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.function.UnaryOperator;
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
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.StreamingHttpOutputMessage;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.http.client.HttpComponentsClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import io.opencelium.common.invoker.RefusalRule;
import io.opencelium.common.invoker.Response;
import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.path.InvokerPath;
import io.opencelium.execution.path.PathSource;
import io.opencelium.execution.path.PathTimeLimitException;
import io.opencelium.execution.path.ReceivedResponse;
import io.opencelium.execution.path.ResponsePath;

@Component(RequestClient.BEAN_NAME)
public final class RequestClient implements AutoCloseable {

	static final String BEAN_NAME = "executionRequestClient";

	private static final int MAX_CAUSES = 16;

	private static final int PROXY_AUTHENTICATION_REQUIRED = 407;

	private static final int TOO_MANY_REQUESTS = 429;

	private static final String REACHED_THE_HOST = "opencelium.request-reached-the-host";

	private static final int READ_BUFFER_BYTES = 8192;

	private static final long TIMER_IDLE_SECONDS = 60;

	private final EvaluationThreads evaluationThreads;

	private final ScheduledExecutorService timer;

	private final UnaryOperator<Duration> connectionLimit;

	@Autowired
	public RequestClient(EvaluationThreads evaluationThreads) {
		this(evaluationThreads, timeLimitTimer());
	}

	public RequestClient(EvaluationThreads evaluationThreads, ScheduledExecutorService timer) {
		// The limit of a connection attempt is less than the time limit: a host with 1 address that does not answer
		// gives the reason NO_CONNECTION or PROXY and not TIMEOUT. Each address of a host has an attempt of its own.
		this(evaluationThreads, timer, timeLimit -> timeLimit.minus(timeLimit.dividedBy(10)));
	}

	RequestClient(EvaluationThreads evaluationThreads, ScheduledExecutorService timer,
			UnaryOperator<Duration> connectionLimit) {
		this.evaluationThreads = evaluationThreads;
		this.timer = timer;
		this.connectionLimit = connectionLimit;
	}

	Duration connectionLimitOf(Duration timeLimit) {
		return connectionLimit.apply(timeLimit);
	}

	private static ScheduledExecutorService timeLimitTimer() {
		ScheduledThreadPoolExecutor timer = new ScheduledThreadPoolExecutor(1,
				Thread.ofPlatform().name("request-time-limit").daemon().factory());
		// Else the timer keeps the HTTP client of a request that ended until the time limit of this request.
		timer.setRemoveOnCancelPolicy(true);
		timer.setKeepAliveTime(TIMER_IDLE_SECONDS, TimeUnit.SECONDS);
		timer.allowCoreThreadTimeOut(true);
		return timer;
	}

	@Override
	public void close() {
		timer.shutdownNow();
	}

	public RequestOutcome send(PreparedRequest request, RequestLimits limits, List<Response> responses,
			Optional<RequestProxy> proxy, List<InvokerPath> valuePaths, List<InvokerPath> optionalPaths,
			List<RefusalRule> refusalRules) {
		return executeVia(proxy, request, limits,
				new ResponseReader<>(reason -> new RequestOutcome(reason, null),
						(response, deadline, proxyGotCredentials) -> outcomeOf(response, limits, responses, valuePaths,
								optionalPaths, refusalRules, deadline, proxyGotCredentials)));
	}

	/** Examines no error condition of an operation: the caller must do it. */
	public FullOutcome sendForFullResponse(PreparedRequest request, RequestLimits limits,
			Optional<RequestProxy> proxy) {
		return sendForFullResponse(request, limits, proxy, List.of());
	}

	public FullOutcome sendForFullResponse(PreparedRequest request, RequestLimits limits, Optional<RequestProxy> proxy,
			List<RefusalRule> refusalRules) {
		return executeVia(proxy, request, limits,
				new ResponseReader<>(reason -> new FullOutcome(reason, null, null),
						(response, deadline, proxyGotCredentials) -> fullOutcomeOf(response,
								limits.maxResponseBodyBytes(), refusalRules, deadline, proxyGotCredentials)));
	}

	private <T> T executeVia(Optional<RequestProxy> proxy, PreparedRequest request, RequestLimits limits,
			ResponseReader<T> reader) {
		return proxy.isPresent() ? executeWith(proxy.get(), request, limits, reader)
				: execute(request, limits, null, reader);
	}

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

	private <T> T execute(PreparedRequest request, RequestLimits limits, ProxyRoute proxy, ResponseReader<T> reader) {
		long deadline = System.nanoTime() + limits.timeout().toNanos();
		RequestHeaders.check(request);
		CloseableHttpClient httpClient = httpClientOf(limits, proxy);
		ScheduledFuture<?> closeAtTheTimeLimit = null;
		try {
			// The read timeout starts again at each read, so only this close ends a response whose status line or
			// headers come 1 byte at a time.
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
	 * In the authentication cache and not in a credentials provider: the first request to the proxy has the credentials
	 * without a challenge, and a challenge of the external system gets none.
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
	 * A new one for each request: the timer closes it at the time limit of this request, and it can accept each
	 * certificate.
	 */
	private CloseableHttpClient httpClientOf(RequestLimits limits, ProxyRoute proxy) {
		Duration timeLimit = limits.timeout();
		PoolingHttpClientConnectionManagerBuilder connections = PoolingHttpClientConnectionManagerBuilder.create()
			.setDefaultConnectionConfig(ConnectionConfig.custom()
				.setConnectTimeout(Timeout.of(connectionLimitOf(timeLimit)))
				.setSocketTimeout(Timeout.of(timeLimit))
				.build());
		connections.setTlsSocketStrategy(limits.tlsCertificateCheck() ? new DefaultClientTlsStrategy(defaultContext())
				: new DefaultClientTlsStrategy(acceptingEachCertificate(), HostnameVerificationPolicy.CLIENT,
						NoopHostnameVerifier.INSTANCE));
		HttpClientBuilder client = HttpClients.custom()
			.setConnectionManager(connections.build())
			// A redirect can go to an address that is not accepted for the secrets of the request.
			.disableRedirectHandling()
			.disableAutomaticRetries()
			.disableCookieManagement()
			.disableContentCompression();
		if (proxy != null) {
			// The interceptor runs after the CONNECT of a tunnel. When the proxy opens no tunnel, the HTTP client gives
			// the answer of the proxy as the response, and only the missing attribute shows this.
			client.setProxy(proxy.host()).addExecInterceptorLast(REACHED_THE_HOST, (request, scope, chain) -> {
				scope.clientContext.setAttribute(REACHED_THE_HOST, Boolean.TRUE);
				return chain.proceed(request, scope);
			});
		}
		// Without the caching, the HTTP client does not read the cache that has the proxy credentials.
		if (proxy == null || !proxy.authenticates()) {
			client.disableAuthCaching();
		}
		return client.build();
	}

	private static SSLContext defaultContext() {
		try {
			return SSLContext.getDefault();
		}
		catch (NoSuchAlgorithmException failure) {
			throw new IllegalStateException("The default TLS context of the JVM does not start.", failure);
		}
	}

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

	private static <T> T exchange(RestClient client, PreparedRequest request, ResponseReader<T> reader, long deadline,
			ProxyRoute proxy, HttpClientContext context) {
		RestClient.RequestBodySpec spec = client.method(HttpMethod.valueOf(request.method()))
			.uri(request.uri())
			.headers(headers -> request.headers().forEach(headers::set));
		if (request.body() != null) {
			// Not a byte array for RestClient: it then reads the header Content-Type and refuses a text that is no
			// media type. It does not count a body that writes itself, so the request gets the length here.
			byte[] body = request.body().getBytes(StandardCharsets.UTF_8);
			spec = spec.headers(headers -> headers.setContentLength(body.length)).body(new BodyBytes(body));
		}
		boolean tunnel = "https".equalsIgnoreCase(request.uri().getScheme());
		// Nobody closes the response: Apache HttpClient reads the rest of a body at its close, without a size limit.
		// The close of the HTTP client drops the connection.
		return spec.exchange((clientRequest, response) -> {
			if (proxy != null && answeredByTheProxy(response.getStatusCode().value(), tunnel, context)) {
				return reader.withoutResponse().apply(RequestOutcome.Reason.PROXY);
			}
			// In a tunnel, only the CONNECT has the proxy credentials.
			boolean proxyGotCredentials = proxy != null && proxy.authenticates() && !tunnel;
			return reader.ofResponse().read(response, deadline, proxyGotCredentials);
		}, false);
	}

	private static boolean answeredByTheProxy(int statusCode, boolean tunnel, HttpClientContext context) {
		if (!tunnel) {
			return statusCode == PROXY_AUTHENTICATION_REQUIRED;
		}
		return context.getAttribute(REACHED_THE_HOST) == null;
	}

	private RequestOutcome outcomeOf(ClientHttpResponse response, RequestLimits limits, List<Response> responses,
			List<InvokerPath> valuePaths, List<InvokerPath> optionalPaths, List<RefusalRule> refusalRules,
			long deadline, boolean proxyGotCredentials) throws IOException {
		int statusCode = response.getStatusCode().value();
		long maxKeptBytes = Math.min(limits.maxResponseBodyBytes(), limits.held().readResponseBytes());
		if (!isSuccess(statusCode)) {
			String body = null;
			// A refusal by a text tells that the response has it, and a proxy page can repeat the proxy password.
			if (!proxyGotCredentials && hasARuleWithAText(refusalRules, statusCode)) {
				BodyRead read = read(response.getBody(), maxKeptBytes, deadline, charsetOf(response.getHeaders()));
				body = read.failure() == null ? read.text() : null;
			}
			return new RequestOutcome(RequestOutcome.Reason.STATUS_CODE, statusCode, Map.of(),
					refusalOf(response.getStatusCode(), retryAfterOf(response), refusalRules, body));
		}
		boolean readsBody = ResponsePath.needsBody(responses, statusCode)
				|| hasARuleWithAText(refusalRules, statusCode)
				|| Stream.concat(valuePaths.stream(), optionalPaths.stream())
					.anyMatch(path -> path.source() == PathSource.BODY);
		Charset keptAs = readsBody ? charsetOf(response.getHeaders()) : null;
		BodyRead read = read(response.getBody(), readsBody ? maxKeptBytes : limits.maxResponseBodyBytes(), deadline,
				keptAs);
		if (read.failure() != null) {
			return new RequestOutcome(read.failure(), statusCode);
		}
		TooManyRequests refusal = refusalOf(response.getStatusCode(), retryAfterOf(response), refusalRules,
				read.text());
		if (refusal != null) {
			return new RequestOutcome(RequestOutcome.Reason.ERROR_CONDITION, statusCode, Map.of(), refusal);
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

	private static FullOutcome fullOutcomeOf(ClientHttpResponse response, long maxBodyBytes,
			List<RefusalRule> refusalRules, long deadline, boolean proxyGotCredentials) throws IOException {
		int statusCode = response.getStatusCode().value();
		RetryAfter retryAfter = retryAfterOf(response);
		// The proxy can write this response and repeat the proxy credentials in it. So the client gives no text of it,
		// and no refusal by a text, which tells that the response has this text.
		if (proxyGotCredentials && !isSuccess(statusCode)) {
			return new FullOutcome(RequestOutcome.Reason.STATUS_CODE, statusCode, null, 0, retryAfter,
					refusalOf(response.getStatusCode(), retryAfter, refusalRules, null));
		}
		BodyRead read = read(response.getBody(), maxBodyBytes, deadline, charsetOf(response.getHeaders()));
		TooManyRequests refusal = refusalOf(response.getStatusCode(), retryAfter, refusalRules,
				read.failure() == null ? read.text() : null);
		RequestOutcome.Reason reason = isSuccess(statusCode) ? read.failure() : RequestOutcome.Reason.STATUS_CODE;
		if (reason == null && refusal != null) {
			reason = RequestOutcome.Reason.ERROR_CONDITION;
		}
		if (read.failure() != null) {
			return new FullOutcome(reason, statusCode, null, 0, retryAfter, refusal);
		}
		return new FullOutcome(reason, statusCode,
				new ReceivedResponse(statusCode, headersOf(response.getHeaders()), read.text()), read.bytes(),
				retryAfter, refusal);
	}

	private static @Nullable RetryAfter retryAfterOf(ClientHttpResponse response) {
		return Optional.ofNullable(response.getHeaders().getFirst(HttpHeaders.RETRY_AFTER))
			.flatMap(RetryAfter::of)
			.orElse(null);
	}

	/**
	 * Without a refusal rule, an error alone is no refusal, except 429: a {@code 403} usually tells that a permission
	 * is missing. {@code body} is {@code null} when the client has no full text of it.
	 */
	private static @Nullable TooManyRequests refusalOf(HttpStatusCode status, @Nullable RetryAfter retryAfter,
			List<RefusalRule> refusalRules, @Nullable String body) {
		boolean refused = status.value() == TOO_MANY_REQUESTS || status.isError() && retryAfter != null
				|| rulesOf(refusalRules, status.value()).anyMatch(
						rule -> rule.contains() == null || body != null && body.contains(rule.contains()));
		return refused ? new TooManyRequests(retryAfter) : null;
	}

	private static boolean hasARuleWithAText(List<RefusalRule> refusalRules, int statusCode) {
		return rulesOf(refusalRules, statusCode).anyMatch(rule -> rule.contains() != null);
	}

	private static Stream<RefusalRule> rulesOf(List<RefusalRule> refusalRules, int statusCode) {
		String status = Integer.toString(statusCode);
		return refusalRules.stream().filter(rule -> status.equals(rule.status()));
	}

	private static boolean isSuccess(int statusCode) {
		return statusCode >= 200 && statusCode < 300;
	}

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

	private static Charset charsetOf(HttpHeaders headers) {
		try {
			MediaType mediaType = headers.getContentType();
			Charset charset = mediaType == null ? null : mediaType.getCharset();
			return charset == null ? StandardCharsets.UTF_8 : charset;
		}
		catch (IllegalArgumentException incorrect) {
			return StandardCharsets.UTF_8;
		}
	}

	private static Map<String, List<String>> headersOf(HttpHeaders headers) {
		Map<String, List<String>> byName = new LinkedHashMap<>();
		headers.forEach(byName::put);
		return byName;
	}

	/** By the difference, because {@link System#nanoTime()} can overflow. */
	private static boolean isPast(long deadline) {
		return System.nanoTime() - deadline >= 0;
	}

	static RequestOutcome.Reason reasonOf(Throwable failure) {
		return reasonOf(failure, false);
	}

	private static RequestOutcome.Reason reasonOf(Throwable failure, boolean throughProxy) {
		Throwable cause = failure;
		for (int depth = 0; cause != null && depth < MAX_CAUSES; depth++) {
			if (throughProxy && isFailureToConnect(cause)) {
				return RequestOutcome.Reason.PROXY;
			}
			// Before the timeout of a socket, because it is a sub-type of it.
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

	/** The factory of Spring refuses each method that is not one of its 8 methods in upper case. */
	private static final class EachMethodRequestFactory extends HttpComponentsClientHttpRequestFactory {

		EachMethodRequestFactory(HttpClient httpClient) {
			super(httpClient);
		}

		@Override
		protected ClassicHttpRequest createHttpUriRequest(HttpMethod method, URI uri) {
			return new HttpUriRequestBase(method.name(), uri);
		}

	}

	private record BodyBytes(byte[] bytes) implements StreamingHttpOutputMessage.Body {

		@Override
		public void writeTo(OutputStream request) throws IOException {
			request.write(bytes);
		}

		@Override
		public boolean repeatable() {
			return true;
		}

		/** Only the size, because the body can hold a credential: a log line can show the text of a record. */
		@Override
		public String toString() {
			return "BodyBytes[size=" + bytes.length + "]";
		}

	}

	private record ProxyRoute(HttpHost host, String username, char[] password) {

		boolean authenticates() {
			return username != null;
		}

		/** Without the address and the credentials of the proxy: a log line can show the text of a record. */
		@Override
		public String toString() {
			return "ProxyRoute[authenticates=" + authenticates() + "]";
		}

	}

	private record ResponseReader<T>(Function<RequestOutcome.Reason, T> withoutResponse, ResponseRead<T> ofResponse) {

	}

	@FunctionalInterface
	private interface ResponseRead<T> {

		T read(ClientHttpResponse response, long deadline, boolean proxyGotCredentials) throws IOException;

	}

	private record BodyRead(RequestOutcome.Reason failure, String text, long bytes) {

		static BodyRead failed(RequestOutcome.Reason reason) {
			return new BodyRead(reason, "", 0);
		}

		/** Without the text, which is the body of a response: a log line can show the text of a record. */
		@Override
		public String toString() {
			return "BodyRead[failure=" + failure + "]";
		}

	}

}
