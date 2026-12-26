package io.opencelium.core.connector.test;

import org.springframework.stereotype.Component;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import io.opencelium.core.auth.UserLine;
import io.opencelium.core.config.LineLimits;
import io.opencelium.core.connector.shared.ConnectorError;

/**
 * Lets core do only a few connector tests at the same time. A test uses a request thread and memory until it ends. The
 * tests have a line of their own, so no other request of an OpenCelium user waits for a test. A user has more than 1
 * place, because 1 slow external system must not stop the tests of the other connectors of the user.
 */
@Component
class ConnectorTestLine implements WebMvcConfigurer {

	static final int TESTS_OF_A_USER = 3;

	/** The frontend can start the tests of some connectors at the same time. */
	private static final int WAITING_TESTS_OF_A_USER = 10;

	/** The other requests of core must have room beside the tests. */
	private static final int TESTS_OF_ALL_USERS = 20;

	@Override
	public void addInterceptors(InterceptorRegistry registry) {
		LineLimits limits = new LineLimits(TESTS_OF_A_USER, WAITING_TESTS_OF_A_USER, TESTS_OF_ALL_USERS);
		registry.addInterceptor(new UserLine(limits, ConnectorError.TESTS_BUSY::response))
			.addPathPatterns(ConnectorTestController.TEST_PATH);
	}

}
