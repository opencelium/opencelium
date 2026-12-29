package io.opencelium.core.auth;

import java.util.function.Supplier;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

import io.opencelium.core.config.LineLimits;
import io.opencelium.core.config.UserPlaces;

/**
 * An interceptor, because the call of a service ends before core sends the first part of the response. The data of a
 * response stays in memory until the client has read almost all of it, so the place must be taken until then.
 */
public final class UserLine implements HandlerInterceptor {

	/** Each line has its own name, so that a request in 2 lines gives both places back. */
	private final String userWithAPlace = UserLine.class.getName() + ".user." + System.identityHashCode(this);

	private final UserPlaces places;

	private final Supplier<ResponseEntity<ProblemDetail>> busy;

	public UserLine(int maxWaitingRequests, Supplier<ResponseEntity<ProblemDetail>> busy) {
		this(LineLimits.oneRequestOfAUser(maxWaitingRequests), busy);
	}

	/**
	 * With a limit for all users together, clients that read their responses slowly can keep the places of the other
	 * users too.
	 */
	public UserLine(LineLimits limits, Supplier<ResponseEntity<ProblemDetail>> busy) {
		this.places = new UserPlaces(limits);
		this.busy = busy;
	}

	@Override
	public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler)
			throws UserLineBusyException {
		if (handler instanceof HandlerMethod method && method.hasMethodAnnotation(InUserLine.class)
				&& request.getUserPrincipal() instanceof Authentication login
				&& login.getPrincipal() instanceof UserPrincipal user) {
			// Before the take: Spring does not call afterCompletion after an exception in this method, so nothing may
			// fail between the take and the end of the method.
			request.setAttribute(userWithAPlace, user);
			if (!places.take(user.tenantId(), user.userId())) {
				request.removeAttribute(userWithAPlace);
				throw new UserLineBusyException(busy.get().getBody());
			}
		}
		return true;
	}

	@Override
	public void afterCompletion(HttpServletRequest request, HttpServletResponse response, Object handler,
			Exception failure) {
		if (request.getAttribute(userWithAPlace) instanceof UserPrincipal user) {
			request.removeAttribute(userWithAPlace);
			places.giveBack(user.tenantId(), user.userId());
		}
	}

}
