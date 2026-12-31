package io.opencelium.core.trigger.webhook;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

import io.opencelium.common.acl.AccessLevel;
import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.monitoring.RunOfATrigger;
import io.opencelium.core.monitoring.RunService;
import io.opencelium.core.trigger.shared.TriggerKey;
import io.opencelium.core.trigger.shared.TriggerList;
import io.opencelium.core.trigger.shared.WriteLogText;
import io.opencelium.core.trigger.webhook.WebhookDocument.StoredParameter;
import io.opencelium.core.trigger.webhook.WebhookDocument.StoredSignature;
import io.opencelium.core.workflow.WorkflowForTrigger;
import io.opencelium.core.workflow.WorkflowsForTriggers;

@Service
class WebhookService {

	private static final int MAX_KEY_TRIES = 10;

	private static final String CHANGED = "changed";

	private static final Log log = LogFactory.getLog(WebhookService.class);

	static final String NOUN = "webhook";

	private static final Comparator<WebhookView> BY_NAMES = TriggerList.byNames(WebhookView::workflow, WebhookView::name,
			WebhookView::key);

	private final WebhookRepository webhooks;

	private final WebhookTenantsRepository webhookTenants;

	private final SignatureKeySecrets signatureKeys;

	private final WebhookDeletion deletion;

	private final WorkflowsForTriggers workflows;

	private final RunService runs;

	private final WriteLogText logText;

	WebhookService(WebhookRepository webhooks, WebhookTenantsRepository webhookTenants,
			SignatureKeySecrets signatureKeys, WebhookDeletion deletion, WorkflowsForTriggers workflows, RunService runs,
			WriteLogText logText) {
		this.webhooks = webhooks;
		this.webhookTenants = webhookTenants;
		this.signatureKeys = signatureKeys;
		this.deletion = deletion;
		this.workflows = workflows;
		this.runs = runs;
		this.logText = logText;
	}

	/// The access comes before the other fields: an error of a field must not show that the workflow exists.
	MakeResult make(UserPrincipal sender, Map<String, @Nullable Object> body) {
		WebhookFields fields = WebhookFields.examine(body);
		if (fields.workflow() == null) {
			return new MakeResult.Invalid(fields.errors());
		}
		return workflows.find(sender, fields.workflow(), AccessLevel.EDIT)
			.map(workflow -> fields.errors().isEmpty() ? keep(sender, workflow.key(), fields)
					: new MakeResult.Invalid(fields.errors()))
			.orElseGet(MakeResult.WorkflowNotFound::new);
	}

	private MakeResult keep(UserPrincipal sender, String workflowKey, WebhookFields fields) {
		String username = logText.usernameOf(sender);
		boolean signed = fields.callForm() == CallForm.SIGNED;
		AccessKey accessKey = signed ? null : AccessKey.make();
		SignatureKey newSignatureKey = signed && fields.signatureKey() == null ? SignatureKey.make() : null;
		SignatureKey signatureKey = newSignatureKey == null ? fields.signatureKey() : newSignatureKey;
		// Before the webhook: a crash between 2 writes must leave no webhook whose tenant a call cannot find.
		String key = keepANewKey(sender.tenantId());
		String signatureKeyId = signatureKey == null ? null : signatureKeys.keep(sender.tenantId(), signatureKey);
		WebhookDocument webhook = new WebhookDocument(key, sender.tenantId().value(), workflowKey, fields.name(),
				fields.enabled(), fields.callForm().text(), StoredParameter.listOf(fields.parameters()),
				accessKey == null ? null : accessKey.hash(), StoredSignature.of(fields.signature()), signatureKeyId, null);
		Optional<WorkflowForTrigger> workflow = findOrDeleteTheSecret(sender.tenantId(), key, signatureKeyId,
				() -> workflows.find(sender, workflowKey, AccessLevel.EDIT));
		if (workflow.isEmpty()) {
			return new MakeResult.WorkflowNotFound();
		}
		// After an error here, the secret must stay: the database can have kept the webhook that names it.
		webhooks.insert(webhook);
		logWrite(username, "made", key, workflowKey);
		WebhookWithLastRun made = new WebhookWithLastRun(WebhookView.of(webhook, workflow.get()), null);
		return new MakeResult.Made(new WebhookWithNewKey(made, accessKey, newSignatureKey));
	}

	/// For the examination again, directly before the write: the access can change after the first one. A refusal is also
	/// an exception of the access control, and after each refusal no secret may stay without a webhook.
	private <T> Optional<T> findOrDeleteTheSecret(TenantId tenant, String webhookKey, @Nullable String secretId,
			Supplier<Optional<T>> examination) {
		Optional<T> found = Optional.empty();
		try {
			found = examination.get();
			return found;
		}
		finally {
			if (found.isEmpty()) {
				signatureKeys.delete(tenant, webhookKey, secretId);
			}
		}
	}

	private String keepANewKey(TenantId tenant) {
		for (int tries = 1; tries <= MAX_KEY_TRIES; tries++) {
			String key = TriggerKey.make();
			if (webhookTenants.keepIfNew(key, tenant)) {
				return key;
			}
		}
		throw new IllegalStateException(
				"Another webhook had the new webhook key in each of " + MAX_KEY_TRIES + " tries.");
	}

	/// Empty for an unknown key and for no access to the workflow: the 2 cases must give the same response.
	Optional<WebhookWithLastRun> read(UserPrincipal reader, String key) {
		return find(reader, key, AccessLevel.VIEW)
			.map(found -> withLastRuns(List.of(found.webhook())).getFirst());
	}

	private List<WebhookWithLastRun> withLastRuns(List<WebhookView> readable) {
		Map<String, RunOfATrigger> lastRuns = runs
			.findLastRunsOf(readable.stream().map(WebhookView::key).collect(Collectors.toSet()));
		return readable.stream()
			.map(webhook -> new WebhookWithLastRun(webhook, lastRuns.get(webhook.key())))
			.toList();
	}

	private Optional<Found> find(UserPrincipal user, String key, AccessLevel needed) {
		return webhooks.findByKey(key)
			.flatMap(stored -> workflows.find(user, stored.workflowKey(), needed)
				.map(workflow -> new Found(stored, WebhookView.of(stored, workflow))));
	}

	/// The access comes before the fields, the same as for the make.
	ChangeResult change(UserPrincipal sender, String key, Map<String, @Nullable Object> body) {
		Optional<Found> before = find(sender, key, AccessLevel.EDIT);
		if (before.isEmpty()) {
			return new ChangeResult.NotFound();
		}
		WebhookDocument stored = before.get().stored();
		ChangeFields fields = ChangeFields.examine(body, stored.signature() != null);
		if (!fields.errors().isEmpty()) {
			return new ChangeResult.Invalid(fields.errors());
		}
		RunOfATrigger lastRun = lastRunBeforeAWriteOf(key);
		CallForm callForm = fields.callForm();
		if (callForm == null || !stored.lacksTheKeyOf(callForm)) {
			return resultOf(write(sender, key, CHANGED, found -> changeWithoutANewKey(key, fields, found, lastRun)));
		}
		return resultOf(callForm == CallForm.SIGNED ? changeWithANewSignatureKey(sender, key, fields, lastRun)
				: changeWithANewAccessKey(sender, key, fields, lastRun));
	}

	private Optional<WebhookWithNewKey> changeWithoutANewKey(String key, ChangeFields fields, Found found,
			@Nullable RunOfATrigger lastRun) {
		return webhooks.change(key, fields)
			.map(stored -> new WebhookWithNewKey(webhookAfter(stored, found, lastRun), null, null));
	}

	/// Another request can give the webhook its access key at the same time. Then that key stays, this response shows
	/// none, and the other fields apply.
	private Optional<WebhookWithNewKey> changeWithANewAccessKey(UserPrincipal sender, String key, ChangeFields fields,
			@Nullable RunOfATrigger lastRun) {
		AccessKey accessKey = AccessKey.make();
		return write(sender, key, CHANGED,
				found -> webhooks.changeWithTheFirstAccessKey(key, fields, accessKey.hash())
					.map(stored -> new WebhookWithNewKey(webhookAfter(stored, found, lastRun), accessKey, null))
					.or(() -> changeWithoutANewKey(key, fields, found, lastRun)));
	}

	/// The same as [#changeWithANewAccessKey], for the signature key.
	private Optional<WebhookWithNewKey> changeWithANewSignatureKey(UserPrincipal sender, String key,
			ChangeFields fields, @Nullable RunOfATrigger lastRun) {
		SignatureKey signatureKey = SignatureKey.make();
		return writeWithANewSecret(sender, key, CHANGED, signatureKey,
				(found, secretId) -> webhooks.changeWithTheFirstSignatureKey(key, fields, secretId)
					.map(stored -> new WebhookWithNewKey(webhookAfter(stored, found, lastRun), null, signatureKey))
					.or(() -> {
						signatureKeys.delete(sender.tenantId(), key, secretId);
						return changeWithoutANewKey(key, fields, found, lastRun);
					}));
	}

	/// The access comes before the fields, the same as for the make. Of 2 requests at the same time, the last write
	/// applies.
	ChangeResult replaceSignatureKey(UserPrincipal sender, String key, Map<String, @Nullable Object> body) {
		if (find(sender, key, AccessLevel.EDIT).isEmpty()) {
			return new ChangeResult.NotFound();
		}
		SignatureKeyFields fields = SignatureKeyFields.examine(body);
		if (!fields.errors().isEmpty()) {
			return new ChangeResult.Invalid(fields.errors());
		}
		SignatureKey made = fields.signatureKey() == null ? SignatureKey.make() : null;
		SignatureKey signatureKey = made == null ? fields.signatureKey() : made;
		RunOfATrigger lastRun = lastRunBeforeAWriteOf(key);
		return resultOf(writeWithANewSecret(sender, key, "replaced the signature key of", signatureKey,
				(found, secretId) -> {
					Optional<WebhookDocument> before = webhooks.replaceSignatureKeyId(key, secretId);
					// No webhook names 1 of the 2 secrets now: the replaced one, or the new one when the webhook is gone.
					signatureKeys.delete(sender.tenantId(), key,
							before.isPresent() ? before.get().signatureKeyId() : secretId);
					return before.map(stored -> new WebhookWithNewKey(webhookAfter(stored, found, lastRun), null, made));
				}));
	}

	private static ChangeResult resultOf(Optional<WebhookWithNewKey> changed) {
		return changed.<ChangeResult>map(ChangeResult.Changed::new).orElseGet(ChangeResult.NotFound::new);
	}

	private static WebhookWithLastRun webhookAfter(WebhookDocument stored, Found before,
			@Nullable RunOfATrigger lastRun) {
		return new WebhookWithLastRun(WebhookView.of(stored, before.webhook().workflow()), lastRun);
	}

	/// Empty for an unknown key and for no access to the workflow, the same as for the read.
	Optional<WebhookWithAccessKey> replaceAccessKey(UserPrincipal sender, String key) {
		if (find(sender, key, AccessLevel.EDIT).isEmpty()) {
			return Optional.empty();
		}
		AccessKey accessKey = AccessKey.make();
		RunOfATrigger lastRun = lastRunBeforeAWriteOf(key);
		return write(sender, key, "replaced the access key of",
				found -> webhooks.replaceAccessKeyHash(key, accessKey.hash())
					.map(stored -> webhookAfter(stored, found, lastRun))
					.map(replaced -> new WebhookWithAccessKey(replaced, accessKey)));
	}

	/// Not after the write: a failed read would then give an error for a write that core did, and nobody would get the new
	/// key.
	private @Nullable RunOfATrigger lastRunBeforeAWriteOf(String key) {
		return runs.findLastRunsOf(Set.of(key)).get(key);
	}

	/// False for an unknown key and for no access to the workflow: the 2 cases must give the same response.
	boolean delete(UserPrincipal sender, String key) {
		if (find(sender, key, AccessLevel.EDIT).isEmpty()) {
			return false;
		}
		return write(sender, key, "deleted", found -> deletion.delete(key) ? Optional.of(found) : Optional.empty())
			.isPresent();
	}

	/// Examines the sender again, directly before the write: the access can change after the first examination, and a
	/// lock or a move to a new owner must hold.
	private <T> Optional<T> write(UserPrincipal sender, String key, String done, Function<Found, Optional<T>> write) {
		String username = logText.usernameOf(sender);
		return find(sender, key, AccessLevel.EDIT)
			.flatMap(found -> logged(username, done, key, found, write.apply(found)));
	}

	/// The same as [#write], for a write that names a new secret. The secret comes first, so that no webhook names a secret
	/// that is not stored. After a failed write it stays: the database can have kept the webhook that names it.
	private <T> Optional<T> writeWithANewSecret(UserPrincipal sender, String key, String done,
			SignatureKey signatureKey, BiFunction<Found, String, Optional<T>> write) {
		String username = logText.usernameOf(sender);
		String secretId = signatureKeys.keep(sender.tenantId(), signatureKey);
		return findOrDeleteTheSecret(sender.tenantId(), key, secretId, () -> find(sender, key, AccessLevel.EDIT))
			.flatMap(found -> logged(username, done, key, found, write.apply(found, secretId)));
	}

	private static <T> Optional<T> logged(String username, String done, String key, Found found, Optional<T> written) {
		written.ifPresent(_ -> logWrite(username, done, key, found.webhook().workflow().key()));
		return written;
	}

	private static void logWrite(String username, String done, String key, String workflowKey) {
		log.info(WriteLogText.ofAUser(username, done, NOUN, Stream.of(key), Stream.of(workflowKey)));
	}

	List<WebhookWithLastRun> list(UserPrincipal reader) {
		return webhooksOf(workflows.findListed(reader));
	}

	List<WebhookWithLastRun> listAll(UserPrincipal reader) {
		return webhooksOf(workflows.findAll(reader));
	}

	/// Empty for an unknown workflow key and for no access: the 2 cases must give the same response.
	Optional<List<WebhookWithLastRun>> listOfWorkflow(UserPrincipal reader, String workflowKey) {
		return workflows.find(reader, workflowKey, AccessLevel.VIEW).map(workflow -> webhooksOf(List.of(workflow)));
	}

	private List<WebhookWithLastRun> webhooksOf(List<WorkflowForTrigger> readable) {
		Map<String, WorkflowForTrigger> byKey = TriggerList.byKey(readable);
		return withLastRuns(webhooks.findByWorkflowKeys(byKey.keySet())
			.stream()
			.map(stored -> WebhookView.of(stored, byKey.get(stored.workflowKey())))
			.sorted(BY_NAMES)
			.toList());
	}

	/// The OpenCelium user has the needed access level on the workflow of this webhook.
	private record Found(WebhookDocument stored, WebhookView webhook) {

	}

}
