package io.opencelium.core.trigger.call;

import java.io.UncheckedIOException;
import java.util.List;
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
import io.opencelium.core.trigger.shared.FieldError;
import io.opencelium.core.trigger.webhook.AccessKeyPlace;
import io.opencelium.core.trigger.webhook.CallRefusal;
import io.opencelium.core.trigger.webhook.CalledWebhook;
import io.opencelium.core.trigger.webhook.CalledWebhookService;

@Service
class WebhookCallService {

	private static final Log log = LogFactory.getLog(WebhookCallService.class);

	private final CalledWebhookService webhooks;

	private final RunStartsForWebhooks starts;

	private final TenantRunner tenants;

	private final ParameterCheck parameters;

	WebhookCallService(CalledWebhookService webhooks, RunStartsForWebhooks starts, TenantRunner tenants,
			ParameterCheck parameters) {
		this.webhooks = webhooks;
		this.starts = starts;
		this.tenants = tenants;
		this.parameters = parameters;
	}

	/// The supplier gives no start data when the body is above its limit.
	CallResult call(String key, String accessKey, AccessKeyPlace place, Supplier<Optional<RunStartData>> startData) {
		return webhooks.findTenantOf(key)
			.map(tenant -> callIn(tenant, key, accessKey, place, startData))
			.orElseGet(CallResult.NotFound::new);
	}

	private CallResult callIn(TenantId tenant, String key, String accessKey, AccessKeyPlace place,
			Supplier<Optional<RunStartData>> startData) {
		AtomicReference<CallResult> result = new AtomicReference<>();
		tenants.run(tenant, () -> result.set(tryToStart(key, accessKey, place, startData)));
		return result.get();
	}

	/// The log line of a failure must come from here: outside the task of the tenant, a line has no tenant ID.
	private CallResult tryToStart(String key, String accessKey, AccessKeyPlace place,
			Supplier<Optional<RunStartData>> startData) {
		try {
			// The read of the start data puts the body into the memory, so it must stay after the check of the access key.
			if (webhooks.findForCall(key, accessKey, place).isEmpty()) {
				return new CallResult.NotFound();
			}
			Optional<RunStartData> ofTheCall = startData.get();
			// Again: a caller can hold back its body, and in the meantime the webhook can get a new access key or go off.
			return webhooks.findForCall(key, accessKey, place)
				.map(webhook -> ofTheCall.map(found -> examineAndStart(webhook, found))
					.orElseGet(() -> refused(webhook, CallRefusal.BODY_TOO_LARGE, new CallResult.BodyTooLarge())))
				.orElseGet(CallResult.NotFound::new);
		}
		catch (UncheckedIOException _) {
			log.warn("A call of the webhook " + key + " started no run: its body did not arrive in full.");
			return new CallResult.Failed();
		}
		catch (RuntimeException failure) {
			// Only the class of an exception goes to the log: its text can hold a value of the call or of the database.
			log.error("A call of the webhook " + key + " failed with an exception of the class "
					+ failure.getClass().getName() + ".");
			return new CallResult.Failed();
		}
	}

	private CallResult examineAndStart(CalledWebhook webhook, RunStartData startData) {
		List<FieldError> errors = parameters.examine(webhook.parameters(), startData);
		return errors.isEmpty() ? start(webhook, startData)
				: refused(webhook, CallRefusal.PARAMETERS_INCORRECT, new CallResult.ParametersIncorrect(errors));
	}

	private CallResult refused(CalledWebhook webhook, CallRefusal refusal, CallResult result) {
		webhooks.countRefused(webhook.key(), refusal);
		return result;
	}

	private CallResult start(CalledWebhook webhook, RunStartData startData) {
		return switch (starts.start(new WebhookStart(webhook.workflowKey(), webhook.key(), webhook.name(), startData))) {
			case WebhookStartResult.Started started -> new CallResult.Started(started.run());
			case WebhookStartResult.Skipped _ ->
				refused(webhook, CallRefusal.RUN_SKIPPED, new CallResult.Skipped());
			case WebhookStartResult.QueueFull _ ->
				refused(webhook, CallRefusal.TOO_MANY_WAITING, new CallResult.QueueFull());
			case WebhookStartResult.WorkflowNotFound _ -> {
				webhooks.delete(webhook.key());
				yield new CallResult.NotFound();
			}
		};
	}

}
