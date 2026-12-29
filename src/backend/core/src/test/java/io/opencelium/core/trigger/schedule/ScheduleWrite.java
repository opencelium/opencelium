package io.opencelium.core.trigger.schedule;

import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.ScheduleRequests;

import static org.assertj.core.api.Assertions.assertThat;

/// The schedule must be on: a request to switch off a schedule that is off already would show no change.
enum ScheduleWrite {

	CHANGE {

		@Override
		MvcTestResult send(MockMvcTester mvc, String sessionJwt, String... keys) {
			return ScheduleRequests.change(mvc, sessionJwt, only(keys), "{\"name\": \"Off\", \"enabled\": false}");
		}

	},

	DELETE {

		@Override
		MvcTestResult send(MockMvcTester mvc, String sessionJwt, String... keys) {
			return ScheduleRequests.delete(mvc, sessionJwt, only(keys));
		}

	},

	SWITCH_LIST {

		@Override
		MvcTestResult send(MockMvcTester mvc, String sessionJwt, String... keys) {
			return ScheduleRequests.switchList(mvc, sessionJwt, ScheduleRequests.switchBody(false, keys));
		}

		@Override
		void assertRefused(MvcTestResult response, HttpStatus status, String code, String key) {
			ScheduleRequests.assertNamesTheKeys(response, status, code, key);
		}

	},

	DELETE_LIST {

		@Override
		MvcTestResult send(MockMvcTester mvc, String sessionJwt, String... keys) {
			return ScheduleRequests.deleteList(mvc, sessionJwt, ScheduleRequests.deleteBody(keys));
		}

		@Override
		void assertRefused(MvcTestResult response, HttpStatus status, String code, String key) {
			ScheduleRequests.assertNamesTheKeys(response, status, code, key);
		}

	};

	abstract MvcTestResult send(MockMvcTester mvc, String sessionJwt, String... keys);

	/// Only the refusal of a list must name the schedule key.
	void assertRefused(MvcTestResult response, HttpStatus status, String code, String key) {
		LoginRequests.assertProblem(response, status, code);
	}

	private static String only(String... keys) {
		assertThat(keys).as("the schedule keys of a request for 1 schedule").hasSize(1);
		return keys[0];
	}

}
