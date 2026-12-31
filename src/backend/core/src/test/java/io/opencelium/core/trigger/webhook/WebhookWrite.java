package io.opencelium.core.trigger.webhook;

import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import io.opencelium.core.testsupport.SignedWebhookRequests;
import io.opencelium.core.testsupport.WebhookRequests;

/// The webhook must be on: a request to switch off a webhook that is off already would show no change.
enum WebhookWrite {

	CHANGE {

		@Override
		MvcTestResult send(MockMvcTester mvc, String sessionJwt, String key) {
			return WebhookRequests.change(mvc, sessionJwt, key, "{\"name\": \"Off\", \"enabled\": false}");
		}

	},

	NEW_ACCESS_KEY {

		@Override
		MvcTestResult send(MockMvcTester mvc, String sessionJwt, String key) {
			return WebhookRequests.replaceTheAccessKey(mvc, sessionJwt, key);
		}

	},

	NEW_SIGNATURE_KEY {

		@Override
		MvcTestResult send(MockMvcTester mvc, String sessionJwt, String key) {
			return SignedWebhookRequests.replaceTheSignatureKey(mvc, sessionJwt, key);
		}

	},

	DELETE {

		@Override
		MvcTestResult send(MockMvcTester mvc, String sessionJwt, String key) {
			return WebhookRequests.delete(mvc, sessionJwt, key);
		}

	};

	abstract MvcTestResult send(MockMvcTester mvc, String sessionJwt, String key);

}
