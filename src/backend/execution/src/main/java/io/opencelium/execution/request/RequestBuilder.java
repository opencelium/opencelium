package io.opencelium.execution.request;

import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;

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
 * its item, and an item without a value gives an empty text. A public item takes its value from the public values, a
 * private item makes its value from its text (see {@link ItemValues}), and each other item takes its value from the
 * protected values. A value in the URL text is not encoded; the value of a path parameter and the name and the value
 * of a query parameter are. The request has each header with a value, except a header that
 * the HTTP client sets itself from the URL, the body and its own rules ({@code Host}, {@code Connection},
 * {@code Content-Length}, {@code Expect} and {@code Upgrade}). It has each path parameter and each query
 * parameter with a default value, and the body of {@link RequestBody} of each body kind, with its media type as the
 * header {@code Content-Type}. A body with an incorrect media type is not part of the request.
 * <p>
 * After it replaces all values, the address of the URL must still be the address that it compared. A protected value
 * can hold a slash, an at sign, a number sign or a question mark, which moves the host or the port of the URL, so a
 * URL with another address, or a URL that does not parse, gives no address and the request is not sent.
 * <p>
 * A small invoker could make a value of gigabytes with private items that each name the next item 2 times, or with a
 * path that names 1 path parameter many times, or overflow the stack with a long sequence of private items that each
 * name the next one. So a sequence of computed items, in which each item names the next one, has
 * {@value ItemValues#MAX_SEQUENCE_LENGTH} computed items or less. The count of characters is the sum of each value
 * that a placeholder gets while the request is built, and of each copy of the value of a path parameter that goes into
 * the URL, after its encoding. It is {@value RequestLimits#MAX_CHARACTERS} or less. A request above a limit gives no
 * prepared request but an {@link IllegalArgumentException}. The comparison of the address before the build reads the
 * public values alone and has its own count with the same limit ({@link RequestAddress#of}): a URL whose public values
 * are above it gives no address, before the builder reads a protected value.
 * <p>
 * A caller can give a smaller limit for these characters, and a largest size for the full request, also with the fixed text
 * of the invoker ({@link HeldSizes}). The builder counts each filled text when it makes the text, so all filled texts
 * together never go above that size. It also counts the request as it is at the end, with each name, escape and header.
 */
@Component(RequestBuilder.BEAN_NAME)
public final class RequestBuilder {

	/**
	 * The name of the bean. The default name {@code requestBuilder} is the name of a bean of the library of the API
	 * documentation, so an application that has both would refuse to start.
	 */
	static final String BEAN_NAME = "executionRequestBuilder";

	private static final String PATH = "path";

	private static final String QUERY = "query";

	private static final String CONTENT_TYPE = "Content-Type";

	/**
	 * @param request           the request of the operation, with its placeholders and escapes
	 * @param config            the items of the config of the invoker; the access of each item decides if its value can
	 *                          take part in the address and where it comes from, and the text and the encode of a
	 *                          private item give its value
	 * @param publicValues      the text of each public item of the connector, by item name
	 * @param acceptedAddresses the accepted addresses of the connector, each as {@code scheme://host:port}
	 * @param protectedValues   gives the text of each protected item of the connector, by item name; called 1 time,
	 *                          and only when the address of the request is an accepted address
	 * @return the prepared request, no address, or the new address; no address also when the public values that the
	 *         placeholders of the URL give have more than {@value RequestLimits#MAX_CHARACTERS} characters in total
	 * @throws IllegalArgumentException when a header value or a default value has an incorrect placeholder or a step
	 *                                  reference, when a sequence of computed items is longer than
	 *                                  {@value ItemValues#MAX_SEQUENCE_LENGTH} items, or when the values of the
	 *                                  placeholders and the copies of the path parameter values in the URL have more
	 *                                  than {@value RequestLimits#MAX_CHARACTERS} characters in total; the message holds
	 *                                  no part of a value or of a text. The protected values are read only for an
	 *                                  accepted address, so a refusal for a limit comes after that read.
	 */
	public RequestPreparation prepare(Request request, List<ConfigItem> config, Map<String, String> publicValues,
			Set<String> acceptedAddresses, Supplier<Map<String, String>> protectedValues) {
		return prepare(request, config, publicValues, acceptedAddresses, protectedValues,
				new StepItemValues(Map.of()));
	}

	/**
	 * Builds the request as {@link #prepare(Request, SharedConnector, Supplier, StepItemValues, HeldSizes)} does, for a caller with 1
	 * request of the connector.
	 *
	 * @param request           the request of the operation or of the authentication step
	 * @param config            the items of the config of the invoker
	 * @param publicValues      the text of each public item of the connector, by item name
	 * @param acceptedAddresses the accepted addresses of the connector, each as {@code scheme://host:port}
	 * @param protectedValues   gives the text of each protected item of the connector, by item name
	 * @param stepValues        the values of the step items, by item name
	 * @return the prepared request, no address, or the new address
	 */
	public RequestPreparation prepare(Request request, List<ConfigItem> config, Map<String, String> publicValues,
			Set<String> acceptedAddresses, Supplier<Map<String, String>> protectedValues, StepItemValues stepValues) {
		return prepare(request, new SharedConnector(config, List.of(), publicValues, acceptedAddresses), protectedValues,
				stepValues, HeldSizes.OF_A_RUN);
	}

	/**
	 * Builds the request as {@link #prepare(Request, List, Map, Set, Supplier)} does, with the values of the step items
	 * of the request. A placeholder of a step item gets its value from the step values, also in the text of a computed
	 * item, and the {@code encode} of that computed item applies last. A step item without a value gives an empty text.
	 * A step item is private, so it takes no part in the address that the builder compares; a step value that moves the
	 * address of the URL gives no address.
	 *
	 * @param request         the request of the operation or of the authentication step, with its placeholders and
	 *                        escapes
	 * @param connector       the items, the public values and the accepted addresses of the connector
	 * @param protectedValues gives the text of each protected item of the connector, by item name; called 1 time,
	 *                        and only when the address of the request is an accepted address
	 * @param stepValues      the values of the step items, by item name
	 * @param held            the sizes that the request can have in the memory
	 * @return the prepared request, no address, or the new address
	 * @throws RequestSizeException     when the request is larger than {@link HeldSizes#requestBytes()}
	 * @throws IllegalArgumentException as {@link #prepare(Request, List, Map, Set, Supplier)} does, with
	 *                                  {@link HeldSizes#valueCharacters()} as the limit of the characters
	 */
	public RequestPreparation prepare(Request request, SharedConnector connector,
			Supplier<Map<String, String>> protectedValues, StepItemValues stepValues, HeldSizes held) {
		Optional<RequestAddress> compared = RequestAddress.of(request.url(), connector);
		if (compared.isEmpty()) {
			return new RequestPreparation.NoAddress();
		}
		if (!connector.acceptedAddresses().contains(compared.get().text())) {
			return new RequestPreparation.NewAddress(compared.get());
		}
		RequestBytes size = new RequestBytes(held.requestBytes());
		ItemValues values = new ItemValues(connector, protectedValues.get(), stepValues.values(), held.valueCharacters());
		UnaryOperator<String> fill = fillOf(values, held.requestBytes());
		Optional<URI> uri = uriOf(request, values, fill, size);
		if (uri.isEmpty() || !compared.equals(RequestAddress.of(uri.get().toString(), List.of(), Map.of()))) {
			return new RequestPreparation.NoAddress();
		}
		Map<String, String> headers = headersOf(request, fill, size);
		Optional<RequestBody> body = request.schema() == null ? Optional.empty()
				: RequestBody.of(request.schema(), fill, size);
		body.ifPresent(present -> {
			size.addHeader(CONTENT_TYPE, present.contentType());
			headers.put(CONTENT_TYPE, present.contentType());
		});
		return new RequestPreparation.Prepared(
				new PreparedRequest(request.method(), uri.get(), headers, body.map(RequestBody::text).orElse(null)));
	}

	/**
	 * Gives a text of the invoker with the values of the items. The parts of a request need all their texts before the
	 * request has its first byte, for example the tree of a JSON body. So the filled texts have a count of their own with
	 * the largest size of the request. No text gets shorter in the request, except a number or a boolean of a JSON body,
	 * for example with spaces around it.
	 */
	private static UnaryOperator<String> fillOf(ItemValues values, long maxBytes) {
		RequestBytes texts = new RequestBytes(maxBytes);
		return text -> {
			String filled = PlaceholderText.replacePlaceholders(text, values::valueOf);
			texts.add(filled);
			return filled;
		};
	}

	/**
	 * The URL with the values of the items, the path parameters and the query parameters; empty when it does not
	 * parse. The path can name 1 path parameter many times, so each copy of its value goes through the count of
	 * {@link ItemValues}. The URL counts for the size of the request.
	 */
	private static Optional<URI> uriOf(Request request, ItemValues values, UnaryOperator<String> fill,
			RequestBytes size) {
		List<Parameter> params = request.params() == null ? List.of() : request.params();
		Map<String, String> pathValues = new HashMap<>();
		for (Parameter parameter : params) {
			if (PATH.equals(parameter.in())) {
				DefaultValue.text(parameter.value(), fill)
					.ifPresent(text -> pathValues.put(parameter.name(), encoded(text)));
			}
		}
		String filled = RequestUrl.fill(request.url(), fill, pathValues, values::counted);
		RequestText url = new RequestText(size).append(filled);
		char separator = filled.indexOf('?') < 0 ? '?' : '&';
		for (Parameter parameter : params) {
			Optional<String> text = QUERY.equals(parameter.in()) ? DefaultValue.text(parameter.value(), fill)
					: Optional.empty();
			if (text.isPresent()) {
				url.append(separator).append(encoded(parameter.name())).append('=').append(encoded(text.get()));
				separator = '&';
			}
		}
		try {
			return Optional.of(new URI(url.text()));
		}
		catch (URISyntaxException notAUri) {
			return Optional.empty();
		}
	}

	/** The text with each character encoded that is not a letter, a digit, or one of {@code -._~}. */
	private static String encoded(String text) {
		return UriUtils.encode(text, StandardCharsets.UTF_8);
	}

	/** Each header with a value, but no header that the HTTP client sets itself. */
	private static Map<String, String> headersOf(Request request, UnaryOperator<String> fill, RequestBytes size) {
		Map<String, String> headers = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
		if (request.headers() == null) {
			return headers;
		}
		for (Header header : request.headers()) {
			if (header.value() != null && !RequestHeaders.isWrittenByTheHttpClient(header.name())) {
				String value = fill.apply(header.value());
				size.addHeader(header.name(), value);
				headers.put(header.name(), value);
			}
		}
		return headers;
	}

}
