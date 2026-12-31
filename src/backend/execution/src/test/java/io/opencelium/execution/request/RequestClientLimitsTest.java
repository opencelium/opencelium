package io.opencelium.execution.request;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.http.HttpConnectTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.github.tomakehurst.wiremock.common.Notifier;
import com.github.tomakehurst.wiremock.http.Fault;
import org.apache.hc.client5.http.ConnectTimeoutException;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.ResourceAccessException;

import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.testsupport.fixture.ShortSends;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTimeout;

/**
 * The request client applies the limits of 1 request. The time limit covers the request and its full response, so a
 * body that does not come in full in the time limit gives {@code TIMEOUT}, also when the status and the headers came in
 * time, and the send ends at the time limit. A response body larger than the size limit gives {@code TOO_LARGE}, with
 * or without the header {@code Content-Length}; a body of exactly the size limit is no failure. A host name that no DNS
 * server knows gives {@code NO_CONNECTION}. A TLS certificate that the trust store refuses gives {@code TLS}, and a
 * request with the TLS certificate check off accepts each certificate; the next request with the check checks the
 * certificate again. The first reason in the order of {@link RequestOutcome.Reason} that applies gives the reason, so a
 * status code outside {@code 2XX} gives {@code STATUS_CODE} before a slow body and before a body that is too large.
 * When the status line came, the outcome has the status code of the response, also with {@code TIMEOUT} for a body
 * that did not come in full in the time limit and with {@code TOO_LARGE}; only a request without a response gives no
 * status code.
 * <p>
 * The external system is a WireMock server on the loopback address with a free port for HTTP and a free port for
 * HTTPS. The TLS certificate of its HTTPS port is the self-signed certificate that WireMock has, for the name
 * {@code Tom Akehurst}: no trust store accepts it, and it does not name the host {@code 127.0.0.1}. A slow body comes
 * from the chunked dribble delay of WireMock: the server waits 1 interval, then sends the status, the headers and the
 * first chunk, and then 1 more chunk after each interval, each in the chunked transfer encoding.
 */
class RequestClientLimitsTest {

	private static final String STATUS_PATH = "/status";

	/** The size limit of the size tests, in bytes: small, so that a body larger than it is cheap. */
	private static final long SIZE_LIMIT = 1024;

	/** The limits of the time tests: a time limit of 2 seconds, and a size limit far above each body of these tests. */
	private static final RequestLimits SHORT_TIME_LIMIT = new RequestLimits(Duration.ofSeconds(2), true,
			10L * 1024 * 1024);

	/** As {@link #SHORT_TIME_LIMIT}, but with 4 seconds: the test of the second byte needs time for a busy computer. */
	private static final RequestLimits TIME_LIMIT_AFTER_THE_SECOND_BYTE = new RequestLimits(Duration.ofSeconds(4), true,
			10L * 1024 * 1024);

	/**
	 * The limits of the size tests, the TLS tests and the test of an unknown host: a time limit far above the time of
	 * each of these requests, and the TLS certificate check on.
	 */
	private static final RequestLimits LIMITS = new RequestLimits(Duration.ofSeconds(10), true, SIZE_LIMIT);

	/** {@link #LIMITS} with the TLS certificate check off. */
	private static final RequestLimits NO_TLS_CHECK = new RequestLimits(Duration.ofSeconds(10), false, SIZE_LIMIT);

	/**
	 * The slow body: 100 chunks of 1 byte, 1 chunk each 100 ms. The status and the headers come after 100 ms, long
	 * before the time limit of 2 seconds, and the full body comes 10 seconds after the request.
	 */
	private static final int SLOW_CHUNKS = 100;

	private static final int SLOW_BODY_MILLIS = 10_000;

	/** The status and the headers come 3 seconds after the request, after the time limit of 2 seconds. */
	private static final int LATE_HEADERS_MILLIS = 3_000;

	/** The longest time of a send that stops at the time limit of 2 seconds: well before the full slow body. */
	private static final Duration LONGEST_SEND = Duration.ofSeconds(5);

	/** The second byte of a body that stops: 3.5 seconds after the first byte, before the time limit of 4 seconds. */
	private static final int SECOND_BYTE_MILLIS = 3_500;

	/**
	 * The longest time of a send that the client ends at the time limit of 4 seconds, when a byte of the body came 3.5
	 * seconds after the request: before the end of the read timeout of 4 seconds after that byte, at 7.5 seconds.
	 */
	private static final Duration AT_THE_TIME_LIMIT = Duration.ofMillis(7_000);

	/** A body in the chunked transfer encoding: 4 chunks in 40 ms, so the response has no header Content-Length. */
	private static final int CHUNKED_CHUNKS = 4;

	private static final int CHUNKED_MILLIS = 40;

	private static WireMockServer externalSystem;

	/** The default threads of the evaluations of the error conditions, as the application makes them. */
	private static final EvaluationThreads EVALUATION_THREADS = new EvaluationThreads();

	private final RequestClient client = new RequestClient(EVALUATION_THREADS);

	@BeforeAll
	static void startTheExternalSystem() {
		externalSystem = new WireMockServer(
				options().bindAddress("127.0.0.1").dynamicPort().dynamicHttpsPort().notifier(new Silent()));
		externalSystem.start();
	}

	@AfterAll
	static void stopTheExternalSystem() {
		externalSystem.stop();
		EVALUATION_THREADS.close();
	}

	@BeforeEach
	void forgetTheAnswersAndTheRequests() {
		externalSystem.resetAll();
	}

	@Test
	void sendGivesTimeoutWithTheStatusCodeAndEndsAtTheTimeLimitWhenTheBodyDoesNotComeInFullInTheTimeLimit() {
		answer(aResponse().withStatus(200).withBody(bodyOf(SLOW_CHUNKS)).withChunkedDribbleDelay(SLOW_CHUNKS,
				SLOW_BODY_MILLIS));

		RequestOutcome outcome = assertTimeout(LONGEST_SEND,
				() -> ShortSends.send(client, get(httpUrl()), SHORT_TIME_LIMIT),
				"the send must end at the time limit, before the full body");

		assertEquals(new RequestOutcome(RequestOutcome.Reason.TIMEOUT, 200), outcome);
	}

	@Test
	void sendGivesTimeoutWithoutStatusCodeWhenTheHeadersDoNotComeInTheTimeLimit() {
		answer(aResponse().withStatus(200).withBody("{\"state\": \"late\"}").withFixedDelay(LATE_HEADERS_MILLIS));

		RequestOutcome outcome = assertTimeout(LONGEST_SEND,
				() -> ShortSends.send(client, get(httpUrl()), SHORT_TIME_LIMIT),
				"the send must end at the time limit, before the headers");

		assertEquals(new RequestOutcome(RequestOutcome.Reason.TIMEOUT, null), outcome);
	}

	/**
	 * The server sends the status, the headers with {@code Content-Length: 100} and 1 byte of the body, and then keeps
	 * the connection open without a byte more. The read of the body waits for a byte that never comes, so only the end
	 * of the time limit can end it. The server is a plain socket, because WireMock sends no part of a body without the
	 * rest of it.
	 */
	@Test
	void sendGivesTimeoutWithTheStatusCodeAndEndsAtTheTimeLimitWhenTheBodyStopsAfterTheFirstByte() throws IOException {
		CountDownLatch testEnded = new CountDownLatch(1);
		try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
				ExecutorService serverThread = Executors.newVirtualThreadPerTaskExecutor()) {
			// A send that makes no connection must not leave the server in its accept, which the close waits for.
			server.setSoTimeout(Math.toIntExact(LONGEST_SEND.toMillis()));
			serverThread.submit(() -> answerWithTheFirstByteOnly(server, testEnded));
			String url = "http://127.0.0.1:" + server.getLocalPort();
			try {
				RequestOutcome outcome = assertTimeout(LONGEST_SEND,
						() -> ShortSends.send(client, get(url), SHORT_TIME_LIMIT),
						"the send must end at the time limit, while the body waits for its next byte");

				assertEquals(new RequestOutcome(RequestOutcome.Reason.TIMEOUT, 200), outcome);
			}
			finally {
				// The close of the executor waits for the server, which holds the socket until this release.
				testEnded.countDown();
			}
		}
	}

	/**
	 * The server sends the status, the headers and 1 byte of the body at once, 1 more byte 3.5 seconds later, and then
	 * nothing. A read timeout that starts again with each byte would end the send 4 seconds after the second byte; the
	 * client ends it at the time limit of 4 seconds.
	 */
	@Test
	void sendGivesTimeoutWithTheStatusCodeAndEndsAtTheTimeLimitWhenTheBodyStopsAfterAByteJustBeforeTheTimeLimit()
			throws IOException {
		CountDownLatch testEnded = new CountDownLatch(1);
		try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
				ExecutorService serverThread = Executors.newVirtualThreadPerTaskExecutor()) {
			server.setSoTimeout(Math.toIntExact(LONGEST_SEND.toMillis()));
			serverThread.submit(() -> answerWithASecondByteAfterThePause(server, testEnded));
			String url = "http://127.0.0.1:" + server.getLocalPort();
			try {
				RequestOutcome outcome = assertTimeout(AT_THE_TIME_LIMIT,
						() -> ShortSends.send(client, get(url), TIME_LIMIT_AFTER_THE_SECOND_BYTE),
						"the send must end at the time limit, not 1 read timeout after the last byte");

				assertEquals(new RequestOutcome(RequestOutcome.Reason.TIMEOUT, 200), outcome);
			}
			finally {
				testEnded.countDown();
			}
		}
	}

	/**
	 * The server accepts the TCP connection and sends no byte of the TLS handshake, so no connection was made. The time
	 * limit is far above the limit of the connection attempt: an attempt that starts late on a busy computer must not
	 * end after it, because the reason is then {@code TIMEOUT}.
	 */
	@Test
	void sendGivesNoConnectionWithoutStatusCodeWhenTheServerAnswersNoTlsHandshake() throws IOException {
		RequestLimits limits = new RequestLimits(Duration.ofSeconds(30), true, SIZE_LIMIT);
		CountDownLatch testEnded = new CountDownLatch(1);
		try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
				ExecutorService serverThread = Executors.newVirtualThreadPerTaskExecutor();
				RequestClient impatient = new RequestClient(EVALUATION_THREADS,
						Executors.newSingleThreadScheduledExecutor(), timeLimit -> Duration.ofSeconds(1))) {
			server.setSoTimeout(Math.toIntExact(limits.timeout().toMillis()));
			serverThread.submit(() -> {
				try (Socket socket = server.accept()) {
					testEnded.await(limits.timeout().toSeconds() * 2, TimeUnit.SECONDS);
				}
				return null;
			});
			String url = "https://127.0.0.1:" + server.getLocalPort();
			try {
				RequestOutcome outcome = assertTimeout(Duration.ofSeconds(15),
						() -> ShortSends.send(impatient, get(url), limits),
						"the send must end at the limit of the connection attempt");

				assertEquals(new RequestOutcome(RequestOutcome.Reason.NO_CONNECTION, null), outcome);
			}
			finally {
				testEnded.countDown();
			}
		}
	}

	@Test
	void connectionLimitOfEndsTheConnectionAttemptBeforeTheTimeLimit() {
		assertEquals(Duration.ofMillis(3_600), client.connectionLimitOf(Duration.ofSeconds(4)));
	}

	/**
	 * A connection attempt without an answer in the time limit ends with the timeout of the connection, a sub-type of
	 * the timeout of a request. No connection exists, so the reason is {@code NO_CONNECTION}. A test with a real
	 * network needs an address that drops each packet, so the failure comes as the exception that RestClient gives.
	 */
	@Test
	void reasonOfGivesNoConnectionWhenTheConnectionAttemptTimesOut() {
		ResourceAccessException failure = new ResourceAccessException("The connection attempt failed.",
				new HttpConnectTimeoutException("No answer to the connection attempt."));

		assertEquals(RequestOutcome.Reason.NO_CONNECTION, RequestClient.reasonOf(failure));
	}

	/**
	 * Apache HttpClient gives a connection attempt without an answer as its own timeout of the connection, a sub-type of
	 * the timeout of a socket. No connection exists, so the reason is {@code NO_CONNECTION} and not {@code TIMEOUT}.
	 */
	@Test
	void reasonOfGivesNoConnectionWhenTheConnectionAttemptOfApacheHttpClientTimesOut() {
		ResourceAccessException failure = new ResourceAccessException("The connection attempt failed.",
				new ConnectTimeoutException("No answer to the connection attempt."));

		assertEquals(RequestOutcome.Reason.NO_CONNECTION, RequestClient.reasonOf(failure));
	}

	/** A read of the socket without an answer in the read timeout: the connection exists, so the reason is the time. */
	@Test
	void reasonOfGivesTimeoutWhenAReadOfTheSocketTimesOut() {
		ResourceAccessException failure = new ResourceAccessException("The read failed.",
				new SocketTimeoutException("No answer to the read."));

		assertEquals(RequestOutcome.Reason.TIMEOUT, RequestClient.reasonOf(failure));
	}

	/** The server sends the status, the headers and a broken chunk of the body, and closes the connection. */
	@Test
	void sendGivesNoConnectionWithTheStatusCodeWhenTheConnectionBreaksInTheBody() {
		answer(aResponse().withStatus(200).withFault(Fault.MALFORMED_RESPONSE_CHUNK));

		RequestOutcome outcome = ShortSends.send(client, get(httpUrl()), LIMITS);

		assertEquals(new RequestOutcome(RequestOutcome.Reason.NO_CONNECTION, 200), outcome);
	}

	/** Reads the request headers, sends the status, the headers and 1 byte, and holds the socket to the test end. */
	private static Void answerWithTheFirstByteOnly(ServerSocket server, CountDownLatch testEnded)
			throws IOException, InterruptedException {
		try (Socket socket = server.accept()) {
			if (!readTheRequestHeaders(socket.getInputStream())) {
				return null;
			}
			OutputStream response = socket.getOutputStream();
			response.write("HTTP/1.1 200 OK\r\nContent-Length: 100\r\n\r\na".getBytes(StandardCharsets.US_ASCII));
			response.flush();
			testEnded.await(LONGEST_SEND.toSeconds() * 2, TimeUnit.SECONDS);
		}
		return null;
	}

	/**
	 * Reads the request headers, sends the status, the headers and 1 byte, 1 more byte after the pause unless the test
	 * ended before, and holds the socket to the test end.
	 */
	private static Void answerWithASecondByteAfterThePause(ServerSocket server, CountDownLatch testEnded)
			throws IOException, InterruptedException {
		try (Socket socket = server.accept()) {
			if (!readTheRequestHeaders(socket.getInputStream())) {
				return null;
			}
			OutputStream response = socket.getOutputStream();
			response.write("HTTP/1.1 200 OK\r\nContent-Length: 100\r\n\r\na".getBytes(StandardCharsets.US_ASCII));
			response.flush();
			if (testEnded.await(SECOND_BYTE_MILLIS, TimeUnit.MILLISECONDS)) {
				return null;
			}
			response.write('b');
			response.flush();
			testEnded.await(LONGEST_SEND.toSeconds() * 2, TimeUnit.SECONDS);
		}
		return null;
	}

	/** Reads the request to the end of its headers; {@code false} when the client closed the connection before. */
	private static boolean readTheRequestHeaders(InputStream request) throws IOException {
		int matched = 0;
		byte[] endOfHeaders = "\r\n\r\n".getBytes(StandardCharsets.US_ASCII);
		while (matched < endOfHeaders.length) {
			int next = request.read();
			if (next == -1) {
				return false;
			}
			matched = next == endOfHeaders[matched] ? matched + 1 : (next == endOfHeaders[0] ? 1 : 0);
		}
		return true;
	}

	@Test
	void sendGivesTheReasonStatusCodeWithTheStatusCodeWhenAnErrorResponseDoesNotComeInFullInTheTimeLimit() {
		answer(aResponse().withStatus(503).withBody(bodyOf(SLOW_CHUNKS)).withChunkedDribbleDelay(SLOW_CHUNKS,
				SLOW_BODY_MILLIS));

		RequestOutcome outcome = assertTimeout(LONGEST_SEND,
				() -> ShortSends.send(client, get(httpUrl()), SHORT_TIME_LIMIT),
				"the send must end before the full body");

		assertEquals(new RequestOutcome(RequestOutcome.Reason.STATUS_CODE, 503), outcome);
	}

	@Test
	void sendGivesNoReasonAndTheStatusCodeWhenTheBodyHasExactlyTheSizeLimit() {
		answer(withContentLength(aResponse().withStatus(200), SIZE_LIMIT));

		RequestOutcome outcome = ShortSends.send(client, get(httpUrl()), LIMITS);

		assertEquals(new RequestOutcome(null, 200), outcome);
	}

	@Test
	void sendGivesTooLargeWithTheStatusCodeWhenTheBodyIsLargerThanTheSizeLimit() {
		answer(withContentLength(aResponse().withStatus(200), SIZE_LIMIT + 1));

		RequestOutcome outcome = ShortSends.send(client, get(httpUrl()), LIMITS);

		assertEquals(new RequestOutcome(RequestOutcome.Reason.TOO_LARGE, 200), outcome);
	}

	@Test
	void sendGivesTooLargeWithTheStatusCodeWhenTheBodyHasNoContentLengthAndIsLargerThanTheSizeLimit() {
		answer(aResponse().withStatus(200).withBody(bodyOf(SIZE_LIMIT + 1)).withChunkedDribbleDelay(CHUNKED_CHUNKS,
				CHUNKED_MILLIS));

		RequestOutcome outcome = ShortSends.send(client, get(httpUrl()), LIMITS);

		assertEquals(new RequestOutcome(RequestOutcome.Reason.TOO_LARGE, 200), outcome);
	}

	@Test
	void sendGivesTheReasonStatusCodeWithTheStatusCodeWhenAnErrorResponseHasABodyLargerThanTheSizeLimit() {
		answer(withContentLength(aResponse().withStatus(503), 2 * SIZE_LIMIT));

		RequestOutcome outcome = ShortSends.send(client, get(httpUrl()), LIMITS);

		assertEquals(new RequestOutcome(RequestOutcome.Reason.STATUS_CODE, 503), outcome);
	}

	/** The top-level domain {@code invalid} is reserved, so no DNS server knows a host name in it. */
	@Test
	void sendGivesNoConnectionWithoutStatusCodeWhenTheHostNameIsUnknown() {
		RequestOutcome outcome = ShortSends.send(client, get("http://unknown.invalid"), LIMITS);

		assertEquals(new RequestOutcome(RequestOutcome.Reason.NO_CONNECTION, null), outcome);
	}

	@Test
	void sendGivesTlsWithoutStatusCodeWhenTheTrustStoreRefusesTheCertificate() {
		answer(aResponse().withStatus(200));

		RequestOutcome outcome = ShortSends.send(client, get(httpsUrl()), LIMITS);

		assertEquals(new RequestOutcome(RequestOutcome.Reason.TLS, null), outcome);
	}

	@Test
	void sendGivesNoReasonAndTheStatusCodeWhenTheTlsCertificateCheckIsOffAndTheTrustStoreRefusesTheCertificate() {
		answer(aResponse().withStatus(200));

		RequestOutcome outcome = ShortSends.send(client, get(httpsUrl()), NO_TLS_CHECK);

		assertEquals(new RequestOutcome(null, 200), outcome);
		externalSystem.verify(1, getRequestedFor(urlPathEqualTo(STATUS_PATH)));
	}

	/** The same client sends both requests, as 1 client of an application sends each request. */
	@Test
	void sendGivesTlsWhenARequestWithTheTlsCertificateCheckFollowsARequestWithTheCheckOff() {
		answer(aResponse().withStatus(200));

		RequestOutcome withoutCheck = ShortSends.send(client, get(httpsUrl()), NO_TLS_CHECK);
		RequestOutcome withCheck = ShortSends.send(client, get(httpsUrl()), LIMITS);

		assertEquals(new RequestOutcome(null, 200), withoutCheck, "the request with the check off");
		assertEquals(new RequestOutcome(RequestOutcome.Reason.TLS, null), withCheck, "the request with the check");
		externalSystem.verify(1, anyRequestedFor(anyUrl()));
	}

	/** The external system answers each request to the status path with the response. */
	private static void answer(ResponseDefinitionBuilder response) {
		externalSystem.stubFor(any(urlPathEqualTo(STATUS_PATH)).willReturn(response));
	}

	/** The response with a body of the size and the header {@code Content-Length} with the size. */
	private static ResponseDefinitionBuilder withContentLength(ResponseDefinitionBuilder response, long size) {
		return response.withHeader("Content-Length", String.valueOf(size)).withBody(bodyOf(size));
	}

	/** A body of the size in bytes: 1 ASCII letter for each byte. */
	private static String bodyOf(long size) {
		return "a".repeat(Math.toIntExact(size));
	}

	/** A {@code GET} request to the status path of the URL without a path, without a header and without a body. */
	private static PreparedRequest get(String url) {
		return new PreparedRequest("GET", URI.create(url + STATUS_PATH), Map.of(), null);
	}

	/** The URL of the HTTP port of the external system, without a path. */
	private static String httpUrl() {
		return "http://127.0.0.1:" + externalSystem.port();
	}

	/** The URL of the HTTPS port of the external system, without a path. */
	private static String httpsUrl() {
		return "https://127.0.0.1:" + externalSystem.httpsPort();
	}

	/** A notifier without output. */
	private static final class Silent implements Notifier {

		@Override
		public void info(String message) {
		}

		@Override
		public void error(String message) {
		}

		@Override
		public void error(String message, Throwable cause) {
		}

	}

}
