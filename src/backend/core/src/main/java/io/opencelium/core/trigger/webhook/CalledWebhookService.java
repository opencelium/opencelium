package io.opencelium.core.trigger.webhook;

import java.time.Clock;
import java.util.Optional;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.springframework.stereotype.Service;

import io.opencelium.common.tenant.TenantId;

/// No method examines an access level, so only a call of a webhook may use them.
@Service
public class CalledWebhookService {

	private static final Log log = LogFactory.getLog(CalledWebhookService.class);

	private final WebhookRepository webhooks;

	private final WebhookTenantsRepository webhookTenants;

	private final WebhookDeletion deletion;

	private final Clock clock;

	CalledWebhookService(WebhookRepository webhooks, WebhookTenantsRepository webhookTenants,
			WebhookDeletion deletion, Clock clock) {
		this.webhooks = webhooks;
		this.webhookTenants = webhookTenants;
		this.deletion = deletion;
		this.clock = clock;
	}

	public Optional<TenantId> findTenantOf(String key) {
		return webhookTenants.findTenantOf(key);
	}

	/// Empty for each reason of a refusal: the answer to the caller must not show which one it is. This method counts the
	/// refused call itself, and only after the access key is correct: an unknown caller must not change the count.
	public Optional<CalledWebhook> findForCall(String key, String accessKey, AccessKeyPlace place) {
		return webhooks.findByKey(key)
			.filter(stored -> new AccessKey(accessKey).hasHash(stored.accessKeyHash()))
			.flatMap(stored -> permit(stored, place));
	}

	private Optional<CalledWebhook> permit(WebhookDocument stored, AccessKeyPlace place) {
		if (!stored.enabled()) {
			countRefused(stored.id(), CallRefusal.WEBHOOK_OFF);
			return Optional.empty();
		}
		if (!stored.readCallForm().permits(place)) {
			countRefused(stored.id(), CallRefusal.WRONG_CALL_FORM);
			return Optional.empty();
		}
		return Optional
			.of(new CalledWebhook(stored.id(), stored.workflowKey(), stored.name(), stored.readParameters()));
	}

	/// Only for a call that [#findForCall] permitted. A failed write of the count ends here: it must not change the answer
	/// to the caller.
	public void countRefused(String key, CallRefusal refusal) {
		try {
			webhooks.countRefused(key, clock.instant(), refusal);
		}
		catch (RuntimeException failure) {
			// Only the class of an exception goes to the log: its text can hold a value of the database.
			log.warn("Core did not count a refused call of the webhook " + key + ": an exception of the class "
					+ failure.getClass().getName() + ".");
		}
	}

	public void delete(String key) {
		deletion.delete(key);
	}

}
