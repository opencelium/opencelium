package io.opencelium.execution.request;

import java.math.BigDecimal;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;
import org.springframework.web.util.UriUtils;

import io.opencelium.common.invoker.ConfigItem;
import io.opencelium.common.invoker.Header;
import io.opencelium.common.invoker.Parameter;
import io.opencelium.common.invoker.PlaceholderText;
import io.opencelium.common.invoker.Request;

/**
 * Builds the request of 1 operation of an invoker from the values of a connector. It compares the address of the
 * request with the accepted addresses of the connector first, from the public values alone, and reads the protected
 * values only for an accepted address.
 * <p>
 * Each placeholder of the URL, of a header value and of the default value of a parameter or a field takes the value of
 * its item, and an item without a value gives an empty text. A public item takes its value from the public values,
 * and each other item from the protected values. A value in the URL text is not encoded; the value of a path parameter
 * and the name and the value of a query parameter are. The request has each header with a value, except a header that
 * the HTTP client of the JDK refuses to take from a caller ({@code Host}, {@code Connection}, {@code Content-Length},
 * {@code Expect} and {@code Upgrade}), because the client sets them itself. It has each path parameter and each query
 * parameter with a default value, and the JSON body of {@link JsonBody}, with the header {@code Content-Type} of the
 * body. A body of another media type is not part of the request.
 * <p>
 * After it replaces all values, the address of the URL must still be the address that it compared. A protected value
 * can hold a slash, an at sign, a number sign or a question mark, which moves the host or the port of the URL, so a
 * URL with another address, or a URL that does not parse, gives no address and the request is not sent.
 */
@Component(RequestBuilder.BEAN_NAME)
public final class RequestBuilder {

	/**
	 * The name of the bean. The default name {@code requestBuilder} is the name of a bean of the library of the API
	 * documentation, so an application that has both would refuse to start.
	 */
	static final String BEAN_NAME = "executionRequestBuilder";

	/** The headers that the HTTP client of the JDK refuses to take from a caller, in lower case. */
	private static final Set<String> RESTRICTED_HEADERS = Set.of("connection", "content-length", "expect", "host",
			"upgrade");

	private static final String PUBLIC = "public";

	private static final String PATH = "path";

	private static final String QUERY = "query";

	private static final String CONTENT_TYPE = "Content-Type";

	/**
	 * @param request           the request of the operation, with its placeholders and escapes
	 * @param config            the items of the config of the invoker; the access of each item decides if its value can
	 *                          take part in the address
	 * @param publicValues      the text of each public item of the connector, by item name
	 * @param acceptedAddresses the accepted addresses of the connector, each as {@code scheme://host:port}
	 * @param protectedValues   gives the text of each protected item of the connector, by item name; called 1 time,
	 *                          and only when the address of the request is an accepted address
	 * @return the prepared request, no address, or the new address
	 * @throws IllegalArgumentException when a header value or a default value has an incorrect placeholder or a step
	 *                                  reference; the message holds no part of the text
	 */
	public RequestPreparation prepare(Request request, List<ConfigItem> config, Map<String, String> publicValues,
			Set<String> acceptedAddresses, Supplier<Map<String, String>> protectedValues) {
		Optional<RequestAddress> compared = RequestAddress.of(request.url(), config, publicValues);
		if (compared.isEmpty()) {
			return new RequestPreparation.NoAddress();
		}
		if (!acceptedAddresses.contains(compared.get().text())) {
			return new RequestPreparation.NewAddress(compared.get());
		}
		Function<String, String> itemValue = itemValueOf(config, publicValues, protectedValues.get());
		Optional<URI> uri = uriOf(request, itemValue);
		if (uri.isEmpty() || !compared.equals(RequestAddress.of(uri.get().toString(), List.of(), Map.of()))) {
			return new RequestPreparation.NoAddress();
		}
		Map<String, String> headers = headersOf(request, itemValue);
		Optional<String> body = request.schema() == null ? Optional.empty()
				: JsonBody.of(request.schema(), itemValue);
		body.ifPresent(text -> headers.put(CONTENT_TYPE, request.schema().contentType()));
		return new RequestPreparation.Prepared(
				new PreparedRequest(request.method(), uri.get(), headers, body.orElse(null)));
	}

	/** A public item takes its text from the public values, each other item from the protected values. */
	private static Function<String, String> itemValueOf(List<ConfigItem> config, Map<String, String> publicValues,
			Map<String, String> protectedValues) {
		Set<String> publicItems = config.stream()
			.filter(item -> PUBLIC.equals(item.access()))
			.map(ConfigItem::name)
			.collect(Collectors.toSet());
		return name -> {
			String text = (publicItems.contains(name) ? publicValues : protectedValues).get(name);
			return text == null ? "" : text;
		};
	}

	/**
	 * The URL with the values of the items, the path parameters and the query parameters; empty when it does not
	 * parse.
	 */
	private static Optional<URI> uriOf(Request request, Function<String, String> itemValue) {
		List<Parameter> params = request.params() == null ? List.of() : request.params();
		Map<String, String> pathValues = new HashMap<>();
		List<String> query = new ArrayList<>();
		for (Parameter parameter : params) {
			Optional<String> text = parameter.value() == null ? Optional.empty()
					: textOf(parameter.value(), itemValue);
			if (text.isPresent() && PATH.equals(parameter.in())) {
				pathValues.put(parameter.name(), encoded(text.get()));
			}
			else if (text.isPresent() && QUERY.equals(parameter.in())) {
				query.add(encoded(parameter.name()) + "=" + encoded(text.get()));
			}
		}
		String url = RequestUrl.fill(request.url(), itemValue, pathValues);
		if (!query.isEmpty()) {
			url = url + (url.indexOf('?') < 0 ? "?" : "&") + String.join("&", query);
		}
		try {
			return Optional.of(new URI(url));
		}
		catch (URISyntaxException notAUri) {
			return Optional.empty();
		}
	}

	/** The text of a default value of a parameter; empty for a value that has no text form. */
	private static Optional<String> textOf(Object value, Function<String, String> itemValue) {
		if (value instanceof String text) {
			return Optional.of(PlaceholderText.replacePlaceholders(text, itemValue));
		}
		if (value instanceof BigDecimal number) {
			return Optional.of(number.toPlainString());
		}
		if (value instanceof Boolean flag) {
			return Optional.of(flag.toString());
		}
		return Optional.empty();
	}

	/** The text with each character encoded that is not a letter, a digit, or one of {@code -._~}. */
	private static String encoded(String text) {
		return UriUtils.encode(text, StandardCharsets.UTF_8);
	}

	/** Each header with a value, but no header that the HTTP client of the JDK sets itself. */
	private static Map<String, String> headersOf(Request request, Function<String, String> itemValue) {
		Map<String, String> headers = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
		if (request.headers() == null) {
			return headers;
		}
		for (Header header : request.headers()) {
			if (header.value() != null && !RESTRICTED_HEADERS.contains(header.name().toLowerCase(Locale.ROOT))) {
				headers.put(header.name(), PlaceholderText.replacePlaceholders(header.value(), itemValue));
			}
		}
		return headers;
	}

}
