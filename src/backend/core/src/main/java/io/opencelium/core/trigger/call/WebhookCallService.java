package io.opencelium.core.trigger.call;

import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.springframework.stereotype.Service;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.common.transport.RunStartData;
import io.opencelium.core.dispatch.RunStartsForWebhooks;
import io.opencelium.core.dispatch.WebhookStart;
import io.opencelium.core.dispatch.WebhookStartResult;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.trigger.webhook.AccessKeyPlace;
import io.opencelium.core.trigger.webhook.CalledWebhook;
import io.opencelium.core.trigger.webhook.CalledWebhookService;

@Service
class WebhookCallService {

	private static final Log log = LogFactory.getLog(WebhookCallService.class);

	private final CalledWebhookService webhooks;

	private final RunStartsForWebhooks starts;

	private final TenantRunner tenants;

	WebhookCallService(CalledWebhookService webhooks, RunStartsForWebhooks starts, TenantRunner tenants) {
		this.webhooks = webhooks;
		this.starts = starts;
		this.tenants = tenants;
	}

	CallResult call(String key, String accessKey, AccessKeyPlace place) {
		return webhooks.findTenantOf(key)
			.map(tenant -> callIn(tenant, key, accessKey, place))
			.orElseGet(CallResult.NotFound::new);
	}

	/// The supplier gives no start data when the body is above its limit.
	CallResult call(String key, String accessKey, AccessKeyPlace place, Supplier<Optional<RunStartData>> startData) {
		throw new UnsupportedOperationException();
	}

	private CallResult callIn(TenantId tenant, String key, String accessKey, AccessKeyPlace place) {
		AtomicReference<CallResult> result = new AtomicReference<>();
		tenants.run(tenant, () -> result.set(tryToStart(key, accessKey, place)));
		return result.get();
	}

	/// The log line of a failure must come from here: outside the task of the tenant, a line has no tenant ID.
	private CallResult tryToStart(String key, String accessKey, AccessKeyPlace place) {
		try {
			return webhooks.findForCall(key, accessKey, place).map(this::start).orElseGet(CallResult.NotFound::new);
		}
		catch (RuntimeException failure) {
			// Only the class of an exception goes to the log: its text can hold a value of the database.
			log.error("A call of the webhook " + key + " failed with an exception of the class "
					+ failure.getClass().getName() + ".");
			return new CallResult.Failed();
		}
	}

	private CallResult start(CalledWebhook webhook) {
		return switch (starts.start(new WebhookStart(webhook.workflowKey(), webhook.key(), webhook.name()))) {
			case WebhookStartResult.Started started -> new CallResult.Started(started.run());
			case WebhookStartResult.Skipped _ -> new CallResult.Skipped();
			case WebhookStartResult.QueueFull _ -> new CallResult.QueueFull();
			case WebhookStartResult.WorkflowNotFound _ -> {
				webhooks.delete(webhook.key());
				yield new CallResult.NotFound();
			}
		};
	}

}
