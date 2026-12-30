package io.opencelium.core.trigger.call;

import java.io.UncheckedIOException;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiFunction;
import java.util.function.Function;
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

	/// `body` gives nothing when the body is above its limit.
	CallResult callWithAnAccessKey(String key, String accessKey, AccessKeyPlace place, Supplier<Optional<byte[]>> body,
			BiFunction<CalledWebhook, byte[], RunStartData> startData) {
		return inTheTenantOf(key, () -> {
			// The read of the body puts it into the memory, so it must stay after the check of the access key.
			if (webhooks.findForCall(key, accessKey, place).isEmpty()) {
				return new CallResult.NotFound();
			}
			Optional<byte[]> ofTheCall = body.get();
			// Again: a caller can hold back its body, and in the meantime the webhook can get a new access key or go off.
			return webhooks.findForCall(key, accessKey, place)
				.map(webhook -> ofTheCall.map(bytes -> examineAndStart(webhook, startData.apply(webhook, bytes)))
					.orElseGet(() -> refused(webhook, CallRefusal.BODY_TOO_LARGE, new CallResult.BodyTooLarge())))
				.orElseGet(CallResult.NotFound::new);
		});
	}

	/// `headers` gives the values of a header by its name, which is not case-sensitive. `body` gives nothing when the body
	/// is above its limit.
	CallResult callWithASignature(String key, Function<String, List<String>> headers, Supplier<Optional<byte[]>> body,
			BiFunction<CalledWebhook, byte[], RunStartData> startData) {
		return inTheTenantOf(key, () -> {
			// Before the body: core must not read the body of a caller who sends no signature at all.
			if (!webhooks.hasASignatureToExamine(key, headers)) {
				return new CallResult.NotFound();
			}
			Optional<byte[]> ofTheCall = body.get();
			// Each case reads the webhook again, because it can change before a caller sends its body. A body above the limit
			// does not count: without the calculation of its signature, core does not know the sender.
			if (ofTheCall.isEmpty()) {
				return webhooks.hasASignatureToExamine(key, headers) ? new CallResult.BodyTooLarge()
						: new CallResult.NotFound();
			}
			return webhooks.findForSignedCall(key, headers, ofTheCall.get())
				.map(webhook -> examineAndStart(webhook, startData.apply(webhook, ofTheCall.get())))
				.orElseGet(CallResult.NotFound::new);
		});
	}

	private CallResult inTheTenantOf(String key, Supplier<CallResult> call) {
		return webhooks.findTenantOf(key)
			.map(tenant -> resultIn(tenant, key, call))
			.orElseGet(CallResult.NotFound::new);
	}

	private CallResult resultIn(TenantId tenant, String key, Supplier<CallResult> call) {
		AtomicReference<CallResult> result = new AtomicReference<>();
		tenants.run(tenant, () -> result.set(resultOrFailure(key, call)));
		return result.get();
	}

	/// The log line of a failure must come from here: outside the task of the tenant, a line has no tenant ID.
	private static CallResult resultOrFailure(String key, Supplier<CallResult> call) {
		try {
			return call.get();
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
