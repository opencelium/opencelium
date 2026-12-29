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

@Component(RequestBuilder.BEAN_NAME)
public final class RequestBuilder {

	/** The default name {@code requestBuilder} is also the name of a bean of springdoc, so core would not start. */
	static final String BEAN_NAME = "executionRequestBuilder";

	private static final String PATH = "path";

	private static final String QUERY = "query";

	private static final String CONTENT_TYPE = "Content-Type";

	public RequestPreparation prepare(Request request, List<ConfigItem> config, Map<String, String> publicValues,
			Set<String> acceptedAddresses, Supplier<Map<String, String>> protectedValues) {
		return prepare(request, config, publicValues, acceptedAddresses, protectedValues,
				new StepItemValues(Map.of()));
	}

	public RequestPreparation prepare(Request request, List<ConfigItem> config, Map<String, String> publicValues,
			Set<String> acceptedAddresses, Supplier<Map<String, String>> protectedValues, StepItemValues stepValues) {
		return prepare(request, new SharedConnector(config, List.of(), publicValues, acceptedAddresses), protectedValues,
				stepValues, HeldSizes.OF_A_RUN);
	}

	public RequestPreparation prepare(Request request, SharedConnector connector,
			Supplier<Map<String, String>> protectedValues, StepItemValues stepValues, HeldSizes held) {
		// Before the read of a protected value, and from the public values alone: only an accepted address gets a
		// secret.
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
		// A protected value or a step value can hold a slash, an at sign, a number sign or a question mark, which moves
		// the host or the port of the URL.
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

	private static UnaryOperator<String> fillOf(ItemValues values, long maxBytes) {
		// A count of their own: the tree of a JSON body holds all its texts before the request has a byte.
		RequestBytes texts = new RequestBytes(maxBytes);
		return text -> {
			String filled = PlaceholderText.replacePlaceholders(text, values::valueOf);
			texts.add(filled);
			return filled;
		};
	}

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
		// The path can name 1 path parameter many times, so each copy of its value counts.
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

	private static String encoded(String text) {
		return UriUtils.encode(text, StandardCharsets.UTF_8);
	}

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
