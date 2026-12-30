package io.opencelium.core.trigger.call;

import java.io.IOException;
import java.util.Collections;
import java.util.Enumeration;
import java.util.Map;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import org.jspecify.annotations.Nullable;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatchers;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/// Other endpoints have a condition on a parameter, so Spring reads the parameters of a call to find its endpoint. Tomcat
/// refuses this read for some queries, and the response then shows the path, which can hold the access key.
@Component
final class HiddenParametersFilter extends OncePerRequestFilter {

	private static final RequestMatcher CALLS = RequestMatchers.anyOf(
			PathPatternRequestMatcher.withDefaults().matcher(WebhookCallController.CALL_PATH),
			PathPatternRequestMatcher.withDefaults().matcher(WebhookCallController.LINK_PATH));

	@Override
	protected boolean shouldNotFilter(HttpServletRequest request) {
		return !CALLS.matches(request);
	}

	@Override
	protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
			throws ServletException, IOException {
		chain.doFilter(new WithoutParameters(request), response);
	}

	private static final class WithoutParameters extends HttpServletRequestWrapper {

		WithoutParameters(HttpServletRequest request) {
			super(request);
		}

		@Override
		public @Nullable String getParameter(String name) {
			return null;
		}

		@Override
		public Map<String, String[]> getParameterMap() {
			return Map.of();
		}

		@Override
		public Enumeration<String> getParameterNames() {
			return Collections.emptyEnumeration();
		}

		@Override
		public String @Nullable [] getParameterValues(String name) {
			return null;
		}

	}

}
