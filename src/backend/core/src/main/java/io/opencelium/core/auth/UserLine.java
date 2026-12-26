package io.opencelium.core.auth;

import java.util.function.Supplier;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

import io.opencelium.core.config.UserPlaces;

/**
 * A line of requests for each OpenCelium user: core handles 1 request of the line at a time for the user, until it
 * sent the full response. The data of a response can be many megabytes, and it stays in memory until the client has
 * read almost the full response. So a client that sends many requests and stops reading could fill the memory of
 * core. A client that reads very slowly keeps the place of its own user for a long time, and it stops no other user.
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
	 * @param maxWaitingRequests how many requests of 1 user can wait at the same time; the next one is refused at once
	 * @param busy               the response of a request that did not get the place of its user in time
	 */
	public UserLine(int maxWaitingRequests, Supplier<ResponseEntity<ProblemDetail>> busy) {
		this.places = new UserPlaces(maxWaitingRequests);
		this.busy = busy;
	}

	/**
	 * Takes the place of the sender. A read with {@code HEAD} loads the same data as with {@code GET}, so it needs a
	 * place too.
	 *
	 * @throws UserLineBusyException when the place did not get free in time
	 */
	@Override
	public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler)
			throws UserLineBusyException {
		if (handler instanceof HandlerMethod method && method.hasMethodAnnotation(InUserLine.class)
				&& request.getUserPrincipal() instanceof Authentication login
				&& login.getPrincipal() instanceof UserPrincipal user) {
			if (!places.take(user.tenantId(), user.userId())) {
				throw new UserLineBusyException(busy.get().getBody());
			}
			request.setAttribute(userWithAPlace, user);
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
