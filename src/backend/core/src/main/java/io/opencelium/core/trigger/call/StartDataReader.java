package io.opencelium.core.trigger.call;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

import jakarta.servlet.http.HttpServletRequest;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import io.opencelium.common.transport.RunStartData;
import io.opencelium.core.settings.SettingReader;
import io.opencelium.core.trigger.webhook.AccessKeyPlace;

/// Never reads a parameter of the servlet request: Tomcat mixes the fields of a form with the query, takes the form out of
/// the body, and refuses a request with many parameters or with an incorrect percent-encoding.
@Component
class StartDataReader {

	static final String MAX_BODY_SIZE_MB = "webhooks.max-body-size-mb";

	private static final int BYTES_PER_MB = 1_048_576;

	private static final List<String> HEADERS_WITH_A_CREDENTIAL = List.of(AccessKeyPlace.HEADER_NAME,
			HttpHeaders.AUTHORIZATION, HttpHeaders.PROXY_AUTHORIZATION);

	private final SettingReader settings;

	StartDataReader(SettingReader settings) {
		this.settings = settings;
	}

	/// Empty when the body is above its limit.
	Optional<RunStartData> read(HttpServletRequest call, String accessKey) {
		return bodyOf(call).map(body -> new RunStartData(queryOf(call), headersOf(call, accessKey),
				new String(body, charsetOf(call.getContentType()))));
	}

	/// Empty when the body is above its limit.
	Optional<byte[]> readBody(HttpServletRequest call) {
		throw new UnsupportedOperationException();
	}

	/// `accessKey` is null for a signed call. `signatureHeader` is null when the webhook has no signature.
	RunStartData startDataOf(HttpServletRequest call, byte[] body, @Nullable String accessKey,
			@Nullable String signatureHeader) {
		throw new UnsupportedOperationException();
	}

	private Optional<byte[]> bodyOf(HttpServletRequest call) {
		int limit = settings.integer(MAX_BODY_SIZE_MB) * BYTES_PER_MB;
		if (call.getContentLengthLong() > limit) {
			return Optional.empty();
		}
		try {
			// 1 byte more shows a body above the limit that came without its length.
			byte[] body = call.getInputStream().readNBytes(limit + 1);
			return body.length > limit ? Optional.empty() : Optional.of(body);
		}
		catch (IOException failure) {
			throw new UncheckedIOException(failure);
		}
	}

	private static Charset charsetOf(@Nullable String mediaType) {
		if (mediaType == null) {
			return StandardCharsets.UTF_8;
		}
		try {
			Charset charset = MediaType.parseMediaType(mediaType).getCharset();
			return charset == null ? StandardCharsets.UTF_8 : charset;
		}
		catch (IllegalArgumentException _) {
			return StandardCharsets.UTF_8;
		}
	}

	private static Map<String, List<String>> queryOf(HttpServletRequest call) {
		Map<String, List<String>> query = new LinkedHashMap<>();
		Stream.ofNullable(call.getQueryString())
			.flatMap(text -> Stream.of(text.split("&")))
			.filter(parameter -> !parameter.isEmpty())
			.forEach(parameter -> {
				int end = parameter.indexOf('=');
				String name = end < 0 ? parameter : parameter.substring(0, end);
				String value = end < 0 ? "" : parameter.substring(end + 1);
				query.computeIfAbsent(decoded(name), _ -> new ArrayList<>()).add(decoded(value));
			});
		return query;
	}

	private static String decoded(String text) {
		try {
			byte[] bytes = StringUtils.uriDecode(text.replace('+', ' '), StandardCharsets.ISO_8859_1)
				.getBytes(StandardCharsets.ISO_8859_1);
			// This decoder refuses bytes that are not UTF-8. Another one replaces them, and the value of the caller is lost.
			return StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
		}
		catch (IllegalArgumentException | CharacterCodingException _) {
			return text;
		}
	}

	/// A proxy can send the link of the call in a header, so each value with the access key also takes its header out.
	private static Map<String, List<String>> headersOf(HttpServletRequest call, String accessKey) {
		Map<String, List<String>> headers = new LinkedHashMap<>();
		for (String name : Collections.list(call.getHeaderNames())) {
			List<String> values = Collections.list(call.getHeaders(name));
			if (HEADERS_WITH_A_CREDENTIAL.stream().noneMatch(name::equalsIgnoreCase)
					&& values.stream().noneMatch(value -> value.contains(accessKey))) {
				headers.put(name, values);
			}
		}
		return headers;
	}

}
