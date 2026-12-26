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
 * A line of requests for each OpenCelium user: core handles only a few requests of the line at the same time for the user,
 * in most lines 1, until it sent the full response. The data of a response can be many megabytes, and it stays in memory
 * until the client has read almost the full response. So a client that sends many requests and stops reading could fill
 * the memory of core. A client that reads very slowly keeps a place of its own user for a long time. It stops no other
 * user, except in a line with a limit for all users together.
 * <p>
 * A feature registers 1 object of this class for the paths of its endpoints. Only the endpoints with
 * {@link InUserLine} are in the line. An endpoint reads its body after the wait, so it keeps no body in memory during
 * the wait. The line does not limit a multipart body that the servlet container reads before the interceptors run, for
 * example that of a {@code GET} request.
 * <p>
 * Only an interceptor can give the place back after the response: the call of a service ends before core sends the
 * first part of the response.
 */
public final class UserLine implements HandlerInterceptor {

	/**
	 * The attribute of a request that has a place in this line: the OpenCelium user of the place. Each line has its own
	 * name, so that a request in 2 lines would give both places back.
	 */
	private final String userWithAPlace = UserLine.class.getName() + ".user." + System.identityHashCode(this);

	private final UserPlaces places;

	private final Supplier<ResponseEntity<ProblemDetail>> busy;

	/**
	 * A line with 1 request of a user at a time.
	 *
	 * @param maxWaitingRequests how many requests of 1 user can wait at the same time; the next one is refused at once
	 * @param busy               the response of a request that did not get the place of its user in time
	 */
	public UserLine(int maxWaitingRequests, Supplier<ResponseEntity<ProblemDetail>> busy) {
		this(LineLimits.oneRequestOfAUser(maxWaitingRequests), busy);
	}

	/**
	 * A line with more than 1 request of a user at the same time, or with a limit for all users together.
	 *
	 * @param limits the limits of the line
	 * @param busy   the response of a request that did not get a place of its user in time, or that is above a limit
	 */
	public UserLine(LineLimits limits, Supplier<ResponseEntity<ProblemDetail>> busy) {
		this.places = new UserPlaces(limits);
		this.busy = busy;
	}

	/**
	 * Takes a place of the sender. A read with {@code HEAD} loads the same data as with {@code GET}, so it needs a
	 * place too.
	 *
	 * @throws UserLineBusyException when no place got free in time, or when the request is above a limit of the line
	 */
	@Override
	public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler)
			throws UserLineBusyException {
		if (handler instanceof HandlerMethod method && method.hasMethodAnnotation(InUserLine.class)
				&& request.getUserPrincipal() instanceof Authentication login
				&& login.getPrincipal() instanceof UserPrincipal user) {
			// Before the take, so that nothing can fail between the take and the end of this method.
			request.setAttribute(userWithAPlace, user);
			if (!places.take(user.tenantId(), user.userId())) {
				request.removeAttribute(userWithAPlace);
				throw new UserLineBusyException(busy.get().getBody());
			}
		}
		return true;
	}

	/** Spring calls this after it wrote the response, and also when the endpoint or the write of the response failed. */
	@Override
	public void afterCompletion(HttpServletRequest request, HttpServletResponse response, Object handler,
			Exception failure) {
		if (request.getAttribute(userWithAPlace) instanceof UserPrincipal user) {
			request.removeAttribute(userWithAPlace);
			places.giveBack(user.tenantId(), user.userId());
		}
	}

}
