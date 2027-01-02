package io.opencelium.core.workflow.template;

import java.io.IOException;
import java.io.InputStream;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.stream.Collectors;

import org.bson.Document;
import org.jspecify.annotations.Nullable;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import io.opencelium.common.acl.AccessLevel;
import io.opencelium.common.acl.AccessRule;
import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.authz.ResourceAccess;
import io.opencelium.core.authz.ResourceAccessDeniedException;
import io.opencelium.core.config.IfMatch;
import io.opencelium.core.connector.nodes.UsableConnectors;
import io.opencelium.core.share.SharedResource;
import io.opencelium.core.share.StoredAcl;
import io.opencelium.core.user.UsernameLookup;
import io.opencelium.core.workflow.legacy.OldTemplateConverter;
import io.opencelium.core.workflow.legacy.OldTemplateResult;
import io.opencelium.core.workflow.rules.CheckResult;
import io.opencelium.core.workflow.rules.ConversionWarnings;
import io.opencelium.core.workflow.rules.OpenPlaceRules;
import io.opencelium.core.workflow.rules.PlaceConnectors;
import io.opencelium.core.workflow.rules.TemplateBodyRules;
import io.opencelium.core.workflow.rules.TemplateDraftRules;
import io.opencelium.core.workflow.rules.TemplateFileRules;
import io.opencelium.core.workflow.rules.TypedCredentialRules;
import io.opencelium.core.workflow.rules.WorkflowRules;
import io.opencelium.core.workflow.shared.BodyReader;
import io.opencelium.core.workflow.shared.BodyResult;
import io.opencelium.core.workflow.shared.CheckResponse;
import io.opencelium.core.workflow.shared.StoredDraft;
import io.opencelium.core.workflow.shared.StoredKeys;
import io.opencelium.core.workflow.shared.WorkflowBody;
import io.opencelium.core.workflow.shared.WorkflowError;
import io.opencelium.core.workflow.store.MakeResult;
import io.opencelium.core.workflow.store.WorkflowService;
import io.opencelium.execution.script.ScriptEngine;

@Service
class WorkflowTemplateService implements SharedResource {

	private static final long FIRST_REVISION = 1;

	private final WorkflowTemplateRepository templates;

	private final WorkflowService workflows;

	private final UsableConnectors connectors;

	private final UsernameLookup users;

	private final ResourceAccess access;

	private final Optional<ScriptEngine> scriptEngine;

	WorkflowTemplateService(WorkflowTemplateRepository templates, WorkflowService workflows,
			UsableConnectors connectors, UsernameLookup users, ResourceAccess access,
			Optional<ScriptEngine> scriptEngine) {
		this.templates = templates;
		this.workflows = workflows;
		this.connectors = connectors;
		this.users = users;
		this.access = access;
		this.scriptEngine = scriptEngine;
	}

	TemplateMakeResult make(UserPrincipal sender, WorkflowBody body) {
		return switch (examine(sender, body, TemplateBodyRules.examine(body))) {
			case TemplateRefusal refusal -> refusal;
			case TemplateExamination.Passed passed ->
				keep(sender, passed.file(), passed.globalVariables(), List.of());
		};
	}

	TemplateUploadResult upload(UserPrincipal sender, WorkflowBody body) {
		if (OldTemplateConverter.isOldFile(body)) {
			Optional<ScriptEngine> ofThisUpload = scriptEngine.<ScriptEngine>map(UploadScriptEngine::new);
			return switch (OldTemplateConverter.convert(body, ofThisUpload)) {
				case OldTemplateResult.Converted converted ->
					keepFile(sender, converted.body(), converted.warnings(), ofThisUpload);
				case OldTemplateResult.UnknownVersion _ -> new TemplateUploadResult.UnknownFormat();
				case OldTemplateResult.InvalidOldTemplate invalid ->
					new TemplateUploadResult.InvalidOldTemplate(invalid.index());
				case OldTemplateResult.IncompleteOldTemplate incomplete ->
					new TemplateUploadResult.IncompleteOldTemplate(incomplete.index(), incomplete.step());
				case OldTemplateResult.TooLarge _ -> new TemplateRefusal.TooLarge();
			};
		}
		// Before each other rule: a later form of the file can have other fields.
		if (!TemplateFile.hasKnownFormat(body)) {
			return new TemplateUploadResult.UnknownFormat();
		}
		return keepFile(sender, body, List.of(), scriptEngine);
	}

	/// Keeps nothing and needs no role: the sender can read the same values in the workflow.
	TemplateDownloadResult downloadDirectly(UserPrincipal sender, WorkflowBody body) {
		return switch (examine(sender, body, TemplateBodyRules.examineDownload(body))) {
			case TemplateRefusal refusal -> refusal;
			case TemplateExamination.Passed passed -> withAcceptedWarnings(body, passed.file());
		};
	}

	/// Empty for an unknown template key and without access.
	Optional<TemplateFile> file(UserPrincipal reader, String key) {
		return findWithLevel(reader, key, AccessLevel.VIEW).map(WorkflowTemplateService::fileOf);
	}

	Optional<TemplateView> read(UserPrincipal reader, String key) {
		return findWithLevel(reader, key, AccessLevel.VIEW)
			.map(template -> viewOf(reader, template, usernameOf(template.owner()), List.of()));
	}

	/// Empty for an unknown template key and without access.
	Optional<MakeResult> use(UserPrincipal sender, String key, WorkflowBody body) {
		return findWithLevel(sender, key, AccessLevel.VIEW).map(template -> makeWorkflow(sender, template, body));
	}

	List<TemplateListItem> list(UserPrincipal reader) {
		return itemsOf(reader, templates.findListedSummaries(reader.userId()));
	}

	List<TemplateListItem> listAll(UserPrincipal reader) {
		return itemsOf(reader, templates.findSummariesWithAccess(reader.userId()));
	}

	/// The access comes first: a sender without access must learn nothing about the workflow template. The revision
	/// number comes before the body, so that an error in the body does not hide a change of another HTTP client.
	TemplateChangeResult change(UserPrincipal sender, String key, IfMatch ifMatch, @Nullable String contentType,
			@Nullable Long contentLength, InputStream body) throws IOException {
		OptionalLong stored = revisionForChange(sender, key);
		if (stored.isEmpty()) {
			return new TemplateChangeResult.Refused(WorkflowError.TEMPLATE_NOT_FOUND);
		}
		long revision = stored.getAsLong();
		Optional<WorkflowError> unmet = WorkflowError.unmetRevision(ifMatch, revision);
		if (unmet.isPresent()) {
			return new TemplateChangeResult.Refused(unmet.get());
		}
		return switch (BodyReader.readRequest(contentType, contentLength, body, WorkflowBody.MAX_BYTES)) {
			case BodyResult.Refused refused -> new TemplateChangeResult.Refused(refused.error());
			case BodyResult.Read read -> replace(sender, key, revision, read.body());
		};
	}

	/// False for an unknown template key and without access.
	boolean delete(UserPrincipal sender, String key) {
		Optional<StoredAcl> stored = findStoredAclWithLevel(sender, key, AccessLevel.DELETE);
		if (stored.isEmpty()) {
			return false;
		}
		access.requireActiveSender(sender.userId(), stored.get().rule());
		boolean deleted = templates.deleteWithAccessByKeys(sender.userId(), List.of(key)) > 0;
		if (!deleted) {
			// Throws when the access level of the sender dropped below delete after the first read.
			findStoredAclWithLevel(sender, key, AccessLevel.DELETE);
		}
		return deleted;
	}

	/// The keys that are unknown or without access. With such a key, or with an access level below delete, core deletes
	/// nothing.
	List<String> deleteMany(UserPrincipal sender, Collection<String> keys) {
		Map<String, AccessRule> rules = templates.findRulesWithAccessByKeys(sender.userId(), keys);
		List<String> withoutAccess = keys.stream().filter(key -> !rules.containsKey(key)).toList();
		if (!withoutAccess.isEmpty()) {
			return withoutAccess;
		}
		List<String> tooLow = keys.stream()
			.filter(key -> !access.levelOf(sender.userId(), rules.get(key)).orElseThrow().contains(AccessLevel.DELETE))
			.toList();
		if (!tooLow.isEmpty()) {
			throw new ResourceAccessDeniedException(tooLow);
		}
		access.requireActiveSenderForOwners(sender.userId(), rules.values().stream().map(AccessRule::owner).toList());
		templates.deleteWithAccessByKeys(sender.userId(), keys);
		return List.of();
	}

	@Override
	public Optional<StoredAcl> readAcl(UserPrincipal sender, String key) {
		return findStoredAclWithLevel(sender, key, AccessLevel.ADMIN);
	}

	@Override
	public boolean replaceAcl(UserPrincipal sender, String key, List<Document> expected, List<Document> entries) {
		return templates.replaceAcl(sender.userId(), key, expected, entries);
	}

	@Override
	public Set<AccessLevel> levels() {
		return LEVELS_WITHOUT_EXECUTE;
	}

	@Override
	public String noun() {
		return "workflow template";
	}

	private TemplateExamination examine(UserPrincipal sender, WorkflowBody body, CheckResult fields) {
		if (!fields.errors().isEmpty()) {
			return new TemplateRefusal.Invalid(fields.toResponse());
		}
		TemplateMakeRequest request = TemplateMakeRequest.of(body);
		Optional<Map<String, Object>> source = workflows.draftForView(sender, request.workflowKey());
		if (source.isEmpty()) {
			return new TemplateRefusal.WorkflowNotFound();
		}
		Map<String, Object> draft = source.get();
		CheckResult check = TemplateDraftRules.examine(draft, scriptEngine);
		if (!check.errors().isEmpty()) {
			return new TemplateRefusal.Invalid(check.toResponse());
		}
		ConnectorPlaces places = ConnectorPlaces.of(draft, request.placeNames());
		CheckResult unknown = TemplateBodyRules.examineConnectors(body, places.namesByConnectorKey().keySet());
		if (!unknown.errors().isEmpty()) {
			return new TemplateRefusal.Invalid(unknown.toResponse());
		}
		TemplateContent content = new TemplateContent(invokersByPlace(sender, places), places.replaceKeysIn(draft));
		return passed(new TemplateFile(request.name(), request.description(), content), check.globalVariables());
	}

	private TemplateMakeResult keepFile(UserPrincipal sender, WorkflowBody body,
			List<CheckResponse.Entry> conversionWarnings, Optional<ScriptEngine> scripts) {
		return switch (examineFile(body, scripts)) {
			case TemplateRefusal refusal -> refusal;
			case TemplateExamination.Passed passed ->
				keep(sender, passed.file(), passed.globalVariables(), conversionWarnings);
		};
	}

	private TemplateExamination examineFile(WorkflowBody body, Optional<ScriptEngine> scripts) {
		CheckResult check = TemplateFileRules.examine(body, scripts);
		if (!check.errors().isEmpty()) {
			return new TemplateRefusal.Invalid(check.toResponse());
		}
		return passed(TemplateFile.of(body), check.globalVariables());
	}

	private static TemplateExamination passed(TemplateFile file, List<String> globalVariables) {
		return file.isTooLarge() ? new TemplateRefusal.TooLarge()
				: new TemplateExamination.Passed(file, globalVariables);
	}

	private TemplateDownloadResult withAcceptedWarnings(WorkflowBody body, TemplateFile file) {
		if (!Boolean.TRUE.equals(body.fields().get(TemplateBodyRules.ACCEPT_WARNINGS))) {
			CheckResult search = TypedCredentialRules.warningsOf(file.content().draft());
			if (!search.warnings().isEmpty()) {
				return new TemplateDownloadResult.PossibleCredential(search.toResponse());
			}
		}
		return new TemplateDownloadResult.Downloaded(file);
	}

	private Optional<WorkflowTemplateDocument> findWithLevel(UserPrincipal user, String key, AccessLevel needed) {
		return templates.findWithAccessByKey(user.userId(), key)
			.filter(template -> access.require(user.userId(), template.rule(), needed).isPresent());
	}

	private Optional<StoredAcl> findStoredAclWithLevel(UserPrincipal user, String key, AccessLevel needed) {
		return templates.findStoredAclWithAccessByKey(user.userId(), key)
			.filter(stored -> access.require(user.userId(), stored.rule(), needed).isPresent());
	}

	private OptionalLong revisionForChange(UserPrincipal sender, String key) {
		Optional<WorkflowTemplateDocument> stored = findWithLevel(sender, key, AccessLevel.EDIT);
		stored.ifPresent(found -> access.requireActiveSender(sender.userId(), found.rule()));
		return stored.stream().mapToLong(WorkflowTemplateDocument::revision).findFirst();
	}

	private TemplateChangeResult replace(UserPrincipal sender, String key, long revision, WorkflowBody body) {
		// Again: an HTTP client can hold back its body, and the access and the revision number can change in the
		// meantime.
		Optional<WorkflowTemplateDocument> found = findWithLevel(sender, key, AccessLevel.EDIT);
		if (found.isEmpty()) {
			return new TemplateChangeResult.Refused(WorkflowError.TEMPLATE_NOT_FOUND);
		}
		WorkflowTemplateDocument stored = found.get();
		if (stored.revision() != revision) {
			return new TemplateChangeResult.Refused(WorkflowError.REVISION_MISMATCH);
		}
		CheckResult check = TemplateBodyRules.examineChange(body);
		if (!check.errors().isEmpty()) {
			return new TemplateChangeResult.Invalid(check.toResponse());
		}
		Map<String, Object> fields = body.fields();
		WorkflowTemplateDocument changed = stored.changedTo(
				(String) fields.getOrDefault(WorkflowRules.NAME, stored.name()),
				fields.containsKey(WorkflowRules.DESCRIPTION) ? (String) fields.get(WorkflowRules.DESCRIPTION)
						: stored.description());
		if (fileOf(changed).isTooLarge()) {
			return new TemplateChangeResult.Refused(WorkflowError.BODY_TOO_LARGE);
		}
		access.requireActiveSender(sender.userId(), stored.rule());
		try {
			if (!templates.replaceWithAccess(sender.userId(), revision, changed)) {
				return new TemplateChangeResult.Refused(findWithLevel(sender, key, AccessLevel.EDIT).isPresent()
						? WorkflowError.REVISION_MISMATCH : WorkflowError.TEMPLATE_NOT_FOUND);
			}
		}
		catch (DuplicateKeyException inUse) {
			return new TemplateChangeResult.Refused(WorkflowError.TEMPLATE_NAME_IN_USE);
		}
		return new TemplateChangeResult.Changed(viewOf(sender, changed, usernameOf(changed.owner()), List.of()));
	}

	private List<TemplateListItem> itemsOf(UserPrincipal reader, List<TemplateSummary> summaries) {
		Map<String, String> usernames = users
			.usernamesOf(summaries.stream().map(summary -> summary.rule().owner()).collect(Collectors.toSet()));
		return summaries.stream()
			.sorted(Comparator.comparing(TemplateSummary::nameKey)
				.thenComparing(summary -> usernames.get(summary.rule().owner()),
						Comparator.nullsLast(Comparator.naturalOrder()))
				.thenComparing(TemplateSummary::key))
			.flatMap(summary -> access.levelOf(reader.userId(), summary.rule())
				.map(level -> new TemplateListItem(summary.key(), summary.name(), summary.description(),
						usernames.get(summary.rule().owner()), level, summary.invokersByPlace()))
				.stream())
			.toList();
	}

	private MakeResult makeWorkflow(UserPrincipal sender, WorkflowTemplateDocument template, WorkflowBody body) {
		TemplateContent content = template.content();
		CheckResult check = PlaceConnectors.examine(body, content.invokersByPlace().keySet(),
				keys -> connectors.keysWithExecute(sender, keys));
		if (check.errors().isEmpty()) {
			check = TemplateBodyRules.examineUse(body);
		}
		if (!check.errors().isEmpty()) {
			return new MakeResult.Invalid(check);
		}
		Map<String, Object> fields = body.fields();
		Map<?, ?> keysByPlace = fields.get(TemplateBodyRules.CONNECTORS) instanceof Map<?, ?> given ? given : Map.of();
		Object description = fields.get(WorkflowRules.DESCRIPTION);
		Map<String, Object> workflow = new LinkedHashMap<>();
		workflow.put(WorkflowRules.NAME, fields.get(WorkflowRules.NAME));
		workflow.put(WorkflowRules.DESCRIPTION, description != null ? description : template.description());
		workflow.put(WorkflowRules.DRAFT, ConnectorPlaces.replaceConnectorsIn(content.draft(), keysByPlace));
		return workflows.makeFromTemplate(sender, new WorkflowBody(workflow));
	}

	private Map<String, @Nullable String> invokersByPlace(UserPrincipal sender, ConnectorPlaces places) {
		Set<String> keys = places.namesByConnectorKey().keySet();
		Map<String, String> invokerNames = connectors.invokerNamesWithView(sender, keys);
		Map<String, @Nullable String> invokers = new LinkedHashMap<>();
		places.namesByConnectorKey().forEach((key, place) -> invokers.put(place, invokerNames.get(key)));
		return invokers;
	}

	private TemplateMakeResult keep(UserPrincipal owner, TemplateFile file, List<String> globalVariables,
			List<CheckResponse.Entry> conversionWarnings) {
		StoredDraft draft = StoredDraft.of(file.content().draft());
		List<WorkflowTemplateDocument.StoredPlace> places = file.content()
			.invokersByPlace()
			.entrySet()
			.stream()
			.map(place -> new WorkflowTemplateDocument.StoredPlace(place.getKey(), place.getValue()))
			.toList();
		// A template file can bring thousands of places, so they count for the size of the document too.
		if (!draft.fitsIntoADocument(WorkflowTemplateDocument.fieldsNextToTheDraft(places, globalVariables))) {
			return new TemplateRefusal.TooLarge();
		}
		// Before the write: the sender can be deleted while the body arrives, and the workflow template would then
		// have no owner.
		String username = usernameOf(owner.userId());
		if (username == null) {
			throw new IllegalStateException("The owner of the make is no user of the current tenant.");
		}
		WorkflowTemplateDocument template = new WorkflowTemplateDocument(StoredKeys.newKey(), owner.tenantId().value(),
				owner.userId(), file.name(), StoredKeys.nameKeyOf(file.name()), file.description(), places,
				draft.nodes(), draft.order(), draft.layout(), globalVariables, List.of(), FIRST_REVISION);
		try {
			templates.insert(template);
		}
		catch (DuplicateKeyException inUse) {
			return new TemplateMakeResult.NameInUse();
		}
		return new TemplateMakeResult.Made(viewOf(owner, template, username, conversionWarnings));
	}

	private static TemplateFile fileOf(WorkflowTemplateDocument template) {
		return new TemplateFile(template.name(), template.description(), template.content());
	}

	private TemplateView viewOf(UserPrincipal user, WorkflowTemplateDocument template, @Nullable String owner,
			List<CheckResponse.Entry> conversionWarnings) {
		TemplateContent content = template.content();
		List<CheckResponse.Entry> credentials = TypedCredentialRules.warningsOf(content.draft())
			.toResponse()
			.warnings();
		// The open places come last, so that they hide no other warning: each later read names them again.
		List<CheckResponse.Entry> warnings = ConversionWarnings.before(
				ConversionWarnings.before(credentials, conversionWarnings),
				OpenPlaceRules.warningsOf(content.draft()).toResponse().warnings());
		AccessLevel level = access.levelOf(user.userId(), template.rule()).orElseThrow();
		return new TemplateView(template.id(), template.name(), template.description(), owner, level, content,
				template.globalVariables(), warnings, template.revision());
	}

	private @Nullable String usernameOf(String userId) {
		return users.usernamesOf(Set.of(userId)).get(userId);
	}

}
