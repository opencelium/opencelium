package io.opencelium.core.workflow.store;

import java.util.Comparator;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;

import org.bson.Document;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import io.opencelium.common.acl.AccessLevel;
import io.opencelium.common.acl.AccessRule;
import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.authz.ResourceAccess;
import io.opencelium.core.authz.StoredAclMapping;
import io.opencelium.core.connector.nodes.UsableConnectors;
import io.opencelium.core.share.SharedResource;
import io.opencelium.core.share.StoredAcl;
import io.opencelium.core.user.UsernameLookup;
import io.opencelium.core.variables.facts.GlobalVariableFacts;
import io.opencelium.core.variables.facts.VariableFacts;
import io.opencelium.core.workflow.TriggersOfWorkflows;
import io.opencelium.core.workflow.rules.CheckResult;
import io.opencelium.core.workflow.rules.WorkflowRules;
import io.opencelium.core.workflow.settings.AppliedSettingsService;
import io.opencelium.core.workflow.shared.AdminSettings;
import io.opencelium.core.workflow.shared.CheckResponse;
import io.opencelium.core.workflow.shared.JsonSize;
import io.opencelium.core.workflow.shared.StoredDraft;
import io.opencelium.core.workflow.shared.StoredKeys;
import io.opencelium.core.workflow.shared.WorkflowBody;
import io.opencelium.core.workflow.shared.WorkflowSettings;
import io.opencelium.core.workflow.shared.WorkflowView;
import io.opencelium.execution.reference.ReferencePath;
import io.opencelium.execution.script.ScriptEngine;

@Service
public class WorkflowService implements SharedResource {

	private static final long FIRST_REVISION = 1;

	private final WorkflowRepository workflows;

	private final UsernameLookup users;

	private final ResourceAccess access;

	private final UsableConnectors connectors;

	private final GlobalVariableFacts globalVariables;

	private final AppliedSettingsService appliedSettings;

	private final Optional<ScriptEngine> scriptEngine;

	private final List<TriggersOfWorkflows> triggers;

	WorkflowService(WorkflowRepository workflows, UsernameLookup users, ResourceAccess access,
			UsableConnectors connectors, GlobalVariableFacts globalVariables, AppliedSettingsService appliedSettings,
			Optional<ScriptEngine> scriptEngine, List<TriggersOfWorkflows> triggers) {
		this.workflows = workflows;
		this.users = users;
		this.access = access;
		this.connectors = connectors;
		this.globalVariables = globalVariables;
		this.appliedSettings = appliedSettings;
		this.scriptEngine = scriptEngine;
		this.triggers = List.copyOf(triggers);
	}

	public Optional<CheckResponse> check(UserPrincipal sender, WorkflowBody body) {
		return switch (body.fields().get(WorkflowRules.KEY)) {
			case null -> Optional.of(examineNew(sender, body, appliedSettings.adminSettings()).toResponse());
			case String key -> findWithLevel(sender, key, AccessLevel.EDIT)
				.map(stored -> examineChange(sender, body, stored, appliedSettings.adminSettings()).toResponse());
			default -> Optional.empty();
		};
	}

	MakeResult make(UserPrincipal owner, WorkflowBody body) {
		AdminSettings adminSettings = appliedSettings.adminSettings();
		CheckResult check = examineNew(owner, body, adminSettings);
		if (!check.errors().isEmpty()) {
			return new MakeResult.Invalid(check);
		}
		WorkflowFields fields = WorkflowFields.of(body);
		StoredDraft draft = StoredDraft.of(fields.draft());
		if (!draft.fitsIntoADocument(check.globalVariables())) {
			return new MakeResult.TooLarge();
		}
		// Before the write: the sender can be deleted while the body arrives, and the workflow would then have no
		// owner.
		String username = usernameOf(owner.userId());
		if (username == null) {
			throw new IllegalStateException("The owner of the make is no user of the current tenant.");
		}
		WorkflowDocument workflow = new WorkflowDocument(StoredKeys.newKey(), owner.tenantId().value(), owner.userId(),
				fields.name(), StoredKeys.nameKeyOf(fields.name()), fields.description(),
				StoredSettings.of(fields.settings()), draft.nodes(), draft.order(), draft.layout(),
				check.globalVariables(), List.of(), FIRST_REVISION);
		try {
			workflows.insert(workflow);
		}
		catch (DuplicateKeyException inUse) {
			return new MakeResult.NameInUse();
		}
		return new MakeResult.Made(viewOf(owner, workflow, draft.toDraft(), username, adminSettings, check));
	}

	/// No body reader limits the size of this workflow, so this method does it, before the rules examine it.
	public MakeResult makeFromTemplate(UserPrincipal owner, WorkflowBody body) {
		return JsonSize.isLargerThan(WorkflowBody.MAX_BYTES, body.fields()) ? new MakeResult.TooLarge()
				: make(owner, body);
	}

	Optional<WorkflowView> read(UserPrincipal reader, String key) {
		return findWithLevel(reader, key, AccessLevel.VIEW).map(stored -> {
			Map<String, Object> draft = stored.draft().toDraft();
			AdminSettings adminSettings = appliedSettings.adminSettings();
			CheckResult check = WorkflowRules.warningsOf(
					new WorkflowBody(Map.of(WorkflowRules.NAME, stored.name(), WorkflowRules.SETTINGS,
							stored.settings().toSettings().toFields(), WorkflowRules.DRAFT, draft)),
					adminSettings, usableBy(reader), publicItemsFor(reader), factsFor(reader, stored.id()));
			return viewOf(reader, stored, draft, usernameOf(stored.owner()), adminSettings, check);
		});
	}

	/**
	 * Empty for an unknown key and without access. Without the warnings, which would cost queries and time that a copy
	 * of the draft does not need.
	 */
	public Optional<Map<String, Object>> draftForView(UserPrincipal reader, String key) {
		return findWithLevel(reader, key, AccessLevel.VIEW).map(stored -> stored.draft().toDraft());
	}

	public OptionalLong revisionForChange(UserPrincipal sender, String key) {
		Optional<WorkflowAccessRevision> stored = findAccessRevision(sender, key, AccessLevel.EDIT);
		stored.ifPresent(found -> access.requireActiveSender(sender.userId(), found.rule()));
		return stored.stream().mapToLong(WorkflowAccessRevision::revision).findFirst();
	}

	public Optional<WorkflowForChange> findForChange(UserPrincipal sender, String key) {
		return findWithLevel(sender, key, AccessLevel.EDIT).map(stored -> {
			Map<String, Object> fields = new LinkedHashMap<>();
			fields.put(WorkflowRules.NAME, stored.name());
			// Also with null, as in the read form: a JSON Patch can only replace or test a part that is there.
			fields.put(WorkflowRules.DESCRIPTION, stored.description());
			fields.put(WorkflowRules.SETTINGS, stored.settings().toSettings().toFields());
			fields.put(WorkflowRules.DRAFT, stored.draft().toDraft());
			return new WorkflowForChange(new WorkflowBody(fields), stored.revision());
		});
	}

	public ReplaceResult replace(UserPrincipal sender, String key, long revision, WorkflowBody body) {
		// Again: an HTTP client can hold back its body, and the access and the revision number can change in the
		// meantime.
		Optional<WorkflowDocument> found = findWithLevel(sender, key, AccessLevel.EDIT);
		if (found.isEmpty()) {
			return new ReplaceResult.NotFound();
		}
		WorkflowDocument stored = found.get();
		if (stored.revision() != revision) {
			return new ReplaceResult.RevisionMismatch();
		}
		AdminSettings adminSettings = appliedSettings.adminSettings();
		CheckResult check = examineChange(sender, body, stored, adminSettings);
		if (!check.errors().isEmpty()) {
			return new ReplaceResult.Invalid(check.toResponse());
		}
		WorkflowFields fields = WorkflowFields.of(body);
		StoredDraft draft = StoredDraft.of(fields.draft());
		if (!draft.fitsIntoADocument(check.globalVariables())) {
			return new ReplaceResult.TooLarge();
		}
		WorkflowDocument changed = stored.changedTo(fields, draft, check.globalVariables());
		access.requireActiveSender(sender.userId(), ruleOf(stored));
		try {
			if (!workflows.replaceWithAccess(sender.userId(), revision, changed)) {
				// Throws when the access level of the sender dropped below edit after the first read.
				return findAccessRevision(sender, key, AccessLevel.EDIT).isPresent() ? new ReplaceResult.RevisionMismatch()
						: new ReplaceResult.NotFound();
			}
		}
		catch (DuplicateKeyException inUse) {
			return new ReplaceResult.NameInUse();
		}
		return new ReplaceResult.Replaced(
				viewOf(sender, changed, draft.toDraft(), usernameOf(changed.owner()), adminSettings, check));
	}

	boolean delete(UserPrincipal sender, String key) {
		// Without the draft, so that a sender can also delete a workflow with a damaged one.
		Optional<WorkflowAccessRevision> stored = findAccessRevision(sender, key, AccessLevel.DELETE);
		if (stored.isEmpty()) {
			return false;
		}
		access.requireActiveSender(sender.userId(), stored.get().rule());
		boolean deleted = workflows.deleteWithAccessByKey(sender.userId(), key);
		if (deleted) {
			triggers.forEach(ofAKind -> ofAKind.deleteOf(key));
		}
		else {
			// Throws when the access level of the sender dropped below delete after the first read.
			findAccessRevision(sender, key, AccessLevel.DELETE);
		}
		return deleted;
	}

	List<WorkflowListItem> list(UserPrincipal reader) {
		return itemsOf(reader, workflows.findListedSummaries(reader.userId()));
	}

	List<WorkflowListItem> listAll(UserPrincipal reader) {
		return itemsOf(reader, workflows.findSummariesWithAccess(reader.userId()));
	}

	@Override
	public Optional<StoredAcl> readAcl(UserPrincipal sender, String key) {
		return workflows.findStoredAclWithAccessByKey(sender.userId(), key)
			.filter(stored -> access.require(sender.userId(), stored.rule(), AccessLevel.ADMIN).isPresent());
	}

	@Override
	public boolean replaceAcl(UserPrincipal sender, String key, List<Document> expected, List<Document> entries) {
		return workflows.replaceAcl(sender.userId(), key, expected, entries);
	}

	@Override
	public Set<AccessLevel> levels() {
		return EnumSet.allOf(AccessLevel.class);
	}

	@Override
	public String noun() {
		return "workflow";
	}

	private List<WorkflowListItem> itemsOf(UserPrincipal reader, List<WorkflowSummary> summaries) {
		Map<String, String> usernames = users
			.usernamesOf(summaries.stream().map(summary -> summary.rule().owner()).collect(Collectors.toSet()));
		return summaries.stream()
			.sorted(Comparator.comparing(WorkflowSummary::nameKey)
				.thenComparing(summary -> usernames.get(summary.rule().owner()),
						Comparator.nullsLast(Comparator.naturalOrder()))
				.thenComparing(WorkflowSummary::key))
			.flatMap(summary -> access.levelOf(reader.userId(), summary.rule())
				.map(level -> WorkflowListItem.of(summary, usernames.get(summary.rule().owner()), level))
				.stream())
			.toList();
	}

	private CheckResult examineNew(UserPrincipal sender, WorkflowBody body, AdminSettings adminSettings) {
		return WorkflowRules.examineNew(body, adminSettings, usableBy(sender), publicItemsFor(sender),
				factsFor(sender, null), scriptEngine);
	}

	private CheckResult examineChange(UserPrincipal sender, WorkflowBody body, WorkflowDocument stored,
			AdminSettings adminSettings) {
		StoredDraft draft = stored.draft();
		return WorkflowRules.examine(body, stored.settings().toSettings(), draft.toNodes(), draft.toOrder(),
				isOwner(sender, stored.owner()), adminSettings, usableBy(sender), publicItemsFor(sender),
				factsFor(sender, stored.id()), scriptEngine);
	}

	private UnaryOperator<Set<String>> usableBy(UserPrincipal user) {
		return keys -> connectors.keysWithExecute(user, keys);
	}

	private UnaryOperator<Map<String, Set<String>>> publicItemsFor(UserPrincipal user) {
		return namesByConnector -> connectors.publicItemsWithExecute(user, namesByConnector);
	}

	private BiFunction<Map<String, Set<ReferencePath>>, Set<String>, Map<String, VariableFacts>> factsFor(
			UserPrincipal user, String workflowKey) {
		return (pathsByName, addresses) -> globalVariables.factsOf(user, workflowKey, pathsByName, addresses);
	}

	private Optional<WorkflowDocument> findWithLevel(UserPrincipal user, String key, AccessLevel needed) {
		return workflows.findWithAccessByKey(user.userId(), key)
			.filter(stored -> access.require(user.userId(), ruleOf(stored), needed).isPresent());
	}

	private Optional<WorkflowAccessRevision> findAccessRevision(UserPrincipal user, String key, AccessLevel needed) {
		return workflows.findAccessRevisionWithAccessByKey(user.userId(), key)
			.filter(stored -> access.require(user.userId(), stored.rule(), needed).isPresent());
	}

	private static boolean isOwner(UserPrincipal user, String owner) {
		return user.userId().equals(owner);
	}

	private String usernameOf(String userId) {
		return users.usernamesOf(Set.of(userId)).get(userId);
	}

	private static AccessRule ruleOf(WorkflowDocument stored) {
		return StoredAclMapping.toRule(stored.owner(), stored.acl());
	}

	/**
	 * {@code adminSettings} must be the ones of the examination, from before the write: an unreadable admin setting
	 * must stop a save, and not only its response.
	 */
	private WorkflowView viewOf(UserPrincipal user, WorkflowDocument stored, Map<String, Object> draft, String username,
			AdminSettings adminSettings, CheckResult check) {
		AccessLevel level = access.levelOf(user.userId(), ruleOf(stored)).orElseThrow();
		WorkflowSettings settings = stored.settings().toSettings();
		return new WorkflowView(stored.id(), stored.name(), stored.description(), username, level, settings,
				appliedSettings.applied(settings, adminSettings), draft, check.toResponse().warnings(),
				stored.revision());
	}

}
