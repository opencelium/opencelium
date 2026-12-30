package io.opencelium.core.trigger.call;

import java.io.IOException;
import java.util.Arrays;
import java.util.List;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.jspecify.annotations.Nullable;
import org.springframework.core.Ordered;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.stereotype.Component;
import org.springframework.web.HttpRequestHandler;
import org.springframework.web.servlet.HandlerExecutionChain;
import org.springframework.web.servlet.HandlerMapping;
import tools.jackson.databind.json.JsonMapper;

/// The endpoints cannot refuse each other method: Spring gives HEAD to the endpoint of GET, and it answers OPTIONS
/// itself.
@Component
final class OtherMethodsRefusal implements HandlerMapping, Ordered {

	private static final List<CallPath> CALL_PATHS = List.of(
			CallPath.of(WebhookCallController.CALL_PATH, HttpMethod.POST),
			CallPath.of(WebhookCallController.LINK_PATH, HttpMethod.GET, HttpMethod.POST));

	private final JsonMapper jsonMapper;

	OtherMethodsRefusal(JsonMapper jsonMapper) {
		this.jsonMapper = jsonMapper;
	}

	@Override
	public int getOrder() {
		return HIGHEST_PRECEDENCE;
	}

	@Override
	public @Nullable HandlerExecutionChain getHandler(HttpServletRequest request) {
		return CALL_PATHS.stream()
			.filter(path -> path.refuses(request))
			.findFirst()
			.map(path -> new HandlerExecutionChain(refusalWith(path.allow())))
			.orElse(null);
	}

	private HttpRequestHandler refusalWith(String allow) {
		return (_, response) -> refuse(response, allow);
	}

	private void refuse(HttpServletResponse response, String allow) throws IOException {
		response.setStatus(CallError.METHOD_NOT_ALLOWED.status().value());
		response.setHeader(HttpHeaders.ALLOW, allow);
		response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
		jsonMapper.writeValue(response.getOutputStream(), CallError.METHOD_NOT_ALLOWED.problem());
	}

	private record CallPath(RequestMatcher path, List<String> methods) {

		static CallPath of(String path, HttpMethod... methods) {
			return new CallPath(PathPatternRequestMatcher.withDefaults().matcher(path),
					Arrays.stream(methods).map(HttpMethod::name).toList());
		}

		boolean refuses(HttpServletRequest request) {
			return !methods.contains(request.getMethod()) && path.matches(request);
		}

		String allow() {
			return String.join(", ", methods);
		}

	}

}
