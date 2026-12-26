package io.opencelium.core.variables.store;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import io.opencelium.core.auth.UserPrincipal;

/**
 * Lets core send only 1 list of the global variables at a time to each OpenCelium user, also with {@code all=true}. A list
 * can hold some megabytes, and they stay in memory until the client has read almost the full response. So a client that
 * opens many lists and stops reading could fill the memory of core. A client that reads very slowly keeps the place of its
 * own user for a long time, and it stops no other user.
 * <p>
 * Only an interceptor can give the place back after the response: the call of the service ends before core sends the first
 * entry.
 */
@Component
class OneListForEachUser implements HandlerInterceptor, WebMvcConfigurer {

	/** The attribute of a request that has a place: the OpenCelium user of the place. */
	private static final String USER_WITH_A_PLACE = OneListForEachUser.class.getName() + ".user";

	private final ListPlaces places = new ListPlaces();

	@Override
	public void addInterceptors(InterceptorRegistry registry) {
		registry.addInterceptor(this).addPathPatterns(GlobalVariableController.PATH);
	}

	/**
	 * Takes the place of the sender for a list, and not for the make, which has the same path. A list with {@code HEAD}
	 * reads the same entries, so it needs a place too.
	 *
	 * @throws ListBusyException when the place did not get free in time
	 */
	@Override
	public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
		if (handler instanceof HandlerMethod method && method.hasMethodAnnotation(GetMapping.class)
				&& request.getUserPrincipal() instanceof Authentication login
				&& login.getPrincipal() instanceof UserPrincipal user) {
			if (!places.take(user)) {
				throw new ListBusyException();
			}
			request.setAttribute(USER_WITH_A_PLACE, user);
		}
		return true;
	}

	/** Spring calls this after it wrote the response, and also when the list or the write of the response failed. */
	@Override
	public void afterCompletion(HttpServletRequest request, HttpServletResponse response, Object handler,
			Exception failure) {
		if (request.getAttribute(USER_WITH_A_PLACE) instanceof UserPrincipal user) {
			request.removeAttribute(USER_WITH_A_PLACE);
			places.giveBack(user);
		}
	}

}
