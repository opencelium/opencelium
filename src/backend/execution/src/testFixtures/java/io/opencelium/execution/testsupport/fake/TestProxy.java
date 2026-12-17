package io.opencelium.execution.testsupport.fake;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;

/**
 * An HTTP proxy for the tests on a free port of {@code 127.0.0.1}, with its record of each request in the order of
 * arrival. It forwards an {@code http} request in the absolute form to its host, in the origin form and with
 * {@code Connection: close}, without the header {@code Proxy-Authorization} and without the headers of 1 connection.
 * For {@code CONNECT host:port} it answers {@code 200} and then copies the bytes of the tunnel in the 2 directions, so
 * it never sees the request inside a TLS tunnel. A host that it cannot reach gets {@code 502}. A request body needs
 * the header {@code Content-Length}; a request with {@code Transfer-Encoding} gets {@code 411}.
 * <p>
 * Without a mode the proxy accepts each request. A test can require the proxy username and the proxy password: each
 * request without the right header {@code Proxy-Authorization} then gets {@code 407} with
 * {@code Proxy-Authenticate: Basic realm="test"}. A test can also refuse each tunnel with a status code, or make the
 * proxy silent: it accepts each connection, records nothing and never answers. The proxy writes nothing to the output,
 * so the output that a test captures holds only the lines of the application.
 */
public final class TestProxy implements AutoCloseable {

	/** The longest head of a request that the proxy reads, in bytes. */
	private static final int MAX_HEAD_BYTES = 64 * 1024;

	private static final String PROXY_AUTHORIZATION = "Proxy-Authorization";

	/** The headers of 1 connection, in lower case: the proxy does not forward them. */
	private static final Set<String> HOP_HEADERS = Set.of("connection", "proxy-connection", "keep-alive",
			"proxy-authorization", "proxy-authenticate", "te", "trailer", "upgrade");

	private final ServerSocket server;

	private final ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor();

	private final Set<Socket> openSockets = ConcurrentHashMap.newKeySet();

	private final List<ProxyRequest> requests = new CopyOnWriteArrayList<>();

	/** The expected value of the header {@code Proxy-Authorization}; {@code null} when the proxy needs none. */
	private volatile String requiredAuthorization;

	/** The status code of the answer to each {@code CONNECT}; 0 when the proxy opens each tunnel. */
	private volatile int tunnelRefusal;

	private volatile boolean silent;

	/** Starts the proxy on a free port of {@code 127.0.0.1}, without a mode. */
	public TestProxy() {
		try {
			server = new ServerSocket(0, 50, InetAddress.getByAddress(new byte[] { 127, 0, 0, 1 }));
		}
		catch (IOException failure) {
			throw new UncheckedIOException("The test proxy does not start.", failure);
		}
		threads.execute(this::acceptEach);
	}

	/** @return the proxy URL, {@code http://127.0.0.1:<port>} */
	public String url() {
		return "http://127.0.0.1:" + port();
	}

	/** @return the port of the proxy on {@code 127.0.0.1} */
	public int port() {
		return server.getLocalPort();
	}

	/**
	 * Answers each request without the basic authentication of the proxy username and the proxy password with
	 * {@code 407}.
	 */
	public void requireCredentials(String username, String password) {
		requiredAuthorization = basicAuthorization(username, password);
	}

	/** Answers each {@code CONNECT} with the status code, for example 403, and opens no tunnel. */
	public void refuseTunnels(int statusCode) {
		tunnelRefusal = statusCode;
	}

	/** Accepts each next connection and never answers on it. */
	public void beSilent() {
		silent = true;
	}

	/** Forgets each recorded request and each mode. */
	public void reset() {
		requests.clear();
		requiredAuthorization = null;
		tunnelRefusal = 0;
		silent = false;
	}

	/** @return each request that the proxy read, in the order of arrival */
	public List<ProxyRequest> requests() {
		return List.copyOf(requests);
	}

	/**
	 * @return the value of the header {@code Proxy-Authorization} of the basic authentication of HTTP with the
	 *         username and the password, encoded as UTF-8
	 */
	public static String basicAuthorization(String username, String password) {
		byte[] credentials = (username + ":" + password).getBytes(StandardCharsets.UTF_8);
		return "Basic " + Base64.getEncoder().encodeToString(credentials);
	}

	/** Stops the proxy and closes each open connection, also a tunnel and a silent connection. */
	@Override
	public void close() {
		closeQuietly(server);
		openSockets.forEach(TestProxy::closeQuietly);
		threads.shutdownNow();
	}

	private void acceptEach() {
		while (!server.isClosed()) {
			Socket client;
			try {
				client = server.accept();
			}
			catch (IOException closed) {
				return;
			}
			openSockets.add(client);
			try {
				threads.execute(() -> serve(client));
			}
			catch (RejectedExecutionException stopped) {
				closeQuietly(client);
			}
		}
	}

	/** Serves 1 connection, and closes it at the end; a failure ends the connection without an output. */
	private void serve(Socket client) {
		try (client) {
			InputStream in = new BufferedInputStream(client.getInputStream());
			if (silent) {
				in.transferTo(OutputStream.nullOutputStream());
				return;
			}
			Head head = Head.read(in);
			if (head == null) {
				return;
			}
			requests.add(new ProxyRequest(head.method(), head.target(), head.header(PROXY_AUTHORIZATION)));
			OutputStream out = client.getOutputStream();
			String required = requiredAuthorization;
			if (required != null && !required.equals(head.header(PROXY_AUTHORIZATION))) {
				answer(out, 407, "Proxy-Authenticate: Basic realm=\"test\"\r\n");
			}
			else if ("CONNECT".equals(head.method())) {
				tunnel(client, in, out, head.target());
			}
			else {
				forward(in, out, head);
			}
		}
		catch (IOException | RuntimeException ended) {
			// The test reads the result at its client; the proxy writes nothing to the output.
		}
		finally {
			openSockets.remove(client);
		}
	}

	/** Opens the tunnel to {@code host:port}, unless the proxy refuses each tunnel. */
	private void tunnel(Socket client, InputStream in, OutputStream out, String target) throws IOException {
		int refusal = tunnelRefusal;
		if (refusal != 0) {
			answer(out, refusal, "");
			return;
		}
		int colon = target.lastIndexOf(':');
		Socket upstream;
		try {
			upstream = new Socket(target.substring(0, colon), Integer.parseInt(target.substring(colon + 1)));
		}
		catch (IOException | RuntimeException unreachable) {
			answer(out, 502, "");
			return;
		}
		openSockets.add(upstream);
		try (upstream) {
			InputStream fromHost = upstream.getInputStream();
			OutputStream toHost = upstream.getOutputStream();
			out.write("HTTP/1.1 200 Connection established\r\n\r\n".getBytes(StandardCharsets.ISO_8859_1));
			out.flush();
			threads.execute(() -> copy(fromHost, out, upstream, client));
			copy(in, toHost, client, upstream);
		}
		finally {
			openSockets.remove(upstream);
		}
	}

	/** Forwards the request in the absolute form to its host and copies the answer back to the client. */
	private void forward(InputStream in, OutputStream out, Head head) throws IOException {
		URI target = absoluteTarget(head.target());
		if (target == null) {
			answer(out, 400, "");
			return;
		}
		if (head.header("Transfer-Encoding") != null) {
			answer(out, 411, "");
			return;
		}
		Socket upstream;
		try {
			upstream = new Socket(target.getHost(), target.getPort() == -1 ? 80 : target.getPort());
		}
		catch (IOException unreachable) {
			answer(out, 502, "");
			return;
		}
		openSockets.add(upstream);
		try (upstream) {
			OutputStream toHost = upstream.getOutputStream();
			toHost.write(originFormOf(head, target).getBytes(StandardCharsets.ISO_8859_1));
			String length = head.header("Content-Length");
			if (length != null) {
				toHost.write(in.readNBytes(Integer.parseInt(length.trim())));
			}
			toHost.flush();
			upstream.getInputStream().transferTo(out);
			out.flush();
		}
		finally {
			openSockets.remove(upstream);
		}
	}

	/** The head of the request to the host: the origin form, each header but the hop headers, and the close. */
	private static String originFormOf(Head head, URI target) {
		String path = target.getRawPath() == null || target.getRawPath().isEmpty() ? "/" : target.getRawPath();
		String query = target.getRawQuery() == null ? "" : "?" + target.getRawQuery();
		StringBuilder request = new StringBuilder();
		request.append(head.method()).append(' ').append(path).append(query).append(" HTTP/1.1\r\n");
		for (String[] header : head.headers()) {
			if (!HOP_HEADERS.contains(header[0].toLowerCase(Locale.ROOT))) {
				request.append(header[0]).append(": ").append(header[1]).append("\r\n");
			}
		}
		return request.append("Connection: close\r\n\r\n").toString();
	}

	/** The target as an {@code http} URL with a host; {@code null} for each other target. */
	private static URI absoluteTarget(String target) {
		try {
			URI uri = new URI(target);
			return "http".equalsIgnoreCase(uri.getScheme()) && uri.getHost() != null ? uri : null;
		}
		catch (URISyntaxException notAUrl) {
			return null;
		}
	}

	/** Copies the bytes until the end of the input, and then closes the 2 sockets of the tunnel. */
	private static void copy(InputStream from, OutputStream to, Socket source, Socket sink) {
		try {
			from.transferTo(to);
		}
		catch (IOException ended) {
			// A closed side ends the tunnel.
		}
		finally {
			closeQuietly(source);
			closeQuietly(sink);
		}
	}

	/** Answers with the status code, the extra header lines, no body, and the close of the connection. */
	private static void answer(OutputStream out, int statusCode, String extraHeaders) throws IOException {
		String answer = "HTTP/1.1 " + statusCode + " Test Proxy\r\n" + extraHeaders
				+ "Content-Length: 0\r\nConnection: close\r\n\r\n";
		out.write(answer.getBytes(StandardCharsets.ISO_8859_1));
		out.flush();
	}

	private static void closeQuietly(AutoCloseable closeable) {
		try {
			closeable.close();
		}
		catch (Exception ignored) {
			// A connection that is closed already needs nothing more.
		}
	}

	/**
	 * A request that the proxy read.
	 *
	 * @param method             the method, for example {@code GET} or {@code CONNECT}
	 * @param target             the target of the request line: the absolute URL of an {@code http} request, or
	 *                           {@code host:port} of a {@code CONNECT}
	 * @param proxyAuthorization the value of the header {@code Proxy-Authorization}; {@code null} without the header
	 */
	public record ProxyRequest(String method, String target, String proxyAuthorization) {

		/** The method, the target and if the header came, without its value: the header holds the proxy password. */
		@Override
		public String toString() {
			return "ProxyRequest[method=" + method + ", target=" + target + ", proxyAuthorization="
					+ (proxyAuthorization == null ? "none" : "given") + "]";
		}

	}

	/**
	 * The head of a request: the request line and the headers in their order.
	 *
	 * @param headers each header as its name and its value
	 */
	private record Head(String method, String target, List<String[]> headers) {

		/** @return the value of the first header with the name, not case-sensitive; {@code null} without it */
		String header(String name) {
			return headers.stream().filter(header -> header[0].equalsIgnoreCase(name)).map(header -> header[1])
				.findFirst().orElse(null);
		}

		/** Reads the head to its empty line; {@code null} when the connection ends before or the head is too long. */
		static Head read(InputStream in) throws IOException {
			ByteArrayOutputStream bytes = new ByteArrayOutputStream();
			int matched = 0;
			byte[] end = "\r\n\r\n".getBytes(StandardCharsets.ISO_8859_1);
			while (matched < end.length) {
				int next = in.read();
				if (next == -1 || bytes.size() >= MAX_HEAD_BYTES) {
					return null;
				}
				bytes.write(next);
				matched = next == end[matched] ? matched + 1 : (next == end[0] ? 1 : 0);
			}
			String[] lines = bytes.toString(StandardCharsets.ISO_8859_1).split("\r\n");
			String[] requestLine = lines[0].split(" ");
			if (requestLine.length != 3) {
				return null;
			}
			List<String[]> headers = new ArrayList<>();
			for (int i = 1; i < lines.length; i++) {
				int colon = lines[i].indexOf(':');
				if (colon > 0) {
					String name = lines[i].substring(0, colon).trim();
					headers.add(new String[] { name, lines[i].substring(colon + 1).trim() });
				}
			}
			return new Head(requestLine[0], requestLine[1], headers);
		}

	}

}
