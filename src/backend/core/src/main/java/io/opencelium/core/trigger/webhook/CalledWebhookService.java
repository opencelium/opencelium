package io.opencelium.core.trigger.webhook;

import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Predicate;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.springframework.stereotype.Service;

import io.opencelium.common.secret.SecretReference;
import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.secrets.signature.CallSignatures;

/// No method examines an access level, so only a call of a webhook may use them.
@Service
public class CalledWebhookService {

	private static final Log log = LogFactory.getLog(CalledWebhookService.class);

	private final WebhookRepository webhooks;

	private final WebhookTenantsRepository webhookTenants;

	private final WebhookDeletion deletion;

	private final CallSignatures signatures;

	private final Clock clock;

	CalledWebhookService(WebhookRepository webhooks, WebhookTenantsRepository webhookTenants,
			WebhookDeletion deletion, CallSignatures signatures, Clock clock) {
		this.webhooks = webhooks;
		this.webhookTenants = webhookTenants;
		this.deletion = deletion;
		this.signatures = signatures;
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
			.flatMap(stored -> permit(stored, callForm -> callForm.permits(place)));
	}

	/// For a signed call before the read of its body. `headers` gives the values of a header by its name, which is not
	/// case-sensitive.
	public boolean hasASignatureToExamine(String key, Function<String, List<String>> headers) {
		return findWithASignature(key, headers).isPresent();
	}

	/// The same as [#findForCall], for a signed call: only a correct signature shows that the caller is the other system.
	public Optional<CalledWebhook> findForSignedCall(String key, Function<String, List<String>> headers, byte[] body) {
		return findWithACorrectSignature(key, headers, body)
			.flatMap(stored -> permit(stored, callForm -> callForm == CallForm.SIGNED));
	}

	private Optional<WebhookDocument> findWithACorrectSignature(String key, Function<String, List<String>> headers,
			byte[] body) {
		Optional<ReceivedSignature> received = findWithASignature(key, headers);
		try {
			return received.filter(signature -> isCorrect(signature, body)).map(ReceivedSignature::webhook);
		}
		catch (RuntimeException failure) {
			// A new signature key or a delete can remove the secret before its read, and the secret provider has no
			// exception of its own for this. So the webhook must show it: an error must not look like an incorrect signature.
			Optional<ReceivedSignature> again = findWithASignature(key, headers);
			if (again.map(ReceivedSignature::signatureKey).equals(received.map(ReceivedSignature::signatureKey))) {
				throw failure;
			}
			return again.filter(signature -> isCorrect(signature, body)).map(ReceivedSignature::webhook);
		}
	}

	private Optional<ReceivedSignature> findWithASignature(String key, Function<String, List<String>> headers) {
		return webhooks.findByKey(key)
			.filter(stored -> stored.signatureKeyId() != null)
			.flatMap(stored -> Optional.ofNullable(stored.readSignature())
				.flatMap(form -> form.signatureIn(headers.apply(form.header())))
				.map(signature -> new ReceivedSignature(stored, signature)));
	}

	private boolean isCorrect(ReceivedSignature received, byte[] body) {
		return signatures.isCorrect(received.signatureKey(), body, received.signature());
	}

	private Optional<CalledWebhook> permit(WebhookDocument stored, Predicate<CallForm> permitted) {
		if (!stored.enabled()) {
			countRefused(stored.id(), CallRefusal.WEBHOOK_OFF);
			return Optional.empty();
		}
		if (!permitted.test(stored.readCallForm())) {
			countRefused(stored.id(), CallRefusal.WRONG_CALL_FORM);
			return Optional.empty();
		}
		SignatureForm signature = stored.readSignature();
		return Optional.of(new CalledWebhook(stored.id(), stored.workflowKey(), stored.name(), stored.readParameters(),
				signature == null ? null : signature.header()));
	}

	/// Only for a call that [#findForCall] or [#findForSignedCall] permitted. A failed write of the count ends here: it
	/// must not change the answer to the caller.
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

	private record ReceivedSignature(WebhookDocument webhook, byte[] signature) {

		SecretReference signatureKey() {
			return new SecretReference(TenantId.of(webhook.tenantId()), webhook.signatureKeyId());
		}

	}

}
