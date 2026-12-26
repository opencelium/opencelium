package io.opencelium.core.workflow.store;

import java.security.SecureRandom;
import java.util.Base64;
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
import io.opencelium.core.authz.ResourceAccessDeniedException;
import io.opencelium.core.authz.StoredAclMapping;
import io.opencelium.core.connector.nodes.UsableConnectors;
import io.opencelium.core.share.SharedResource;
import io.opencelium.core.share.StoredAcl;
import io.opencelium.core.user.UsernameLookup;
import io.opencelium.core.variables.facts.GlobalVariableFacts;
import io.opencelium.core.variables.facts.VariableFacts;
import io.opencelium.core.workflow.rules.CheckResult;
import io.opencelium.core.workflow.rules.WorkflowRules;
import io.opencelium.core.workflow.settings.AppliedSettingsService;
import io.opencelium.core.workflow.shared.AdminSettings;
import io.opencelium.core.workflow.shared.CheckResponse;
import io.opencelium.core.workflow.shared.ScriptsBusyException;
import io.opencelium.core.workflow.shared.WorkflowBody;
import io.opencelium.core.workflow.shared.WorkflowSettings;
import io.opencelium.core.workflow.shared.WorkflowView;
import io.opencelium.execution.reference.ReferencePath;

/**
 * The workflows of an OpenCelium user: the check of a workflow without a save, the make, the read, the replace and the
 * delete of 1 workflow, and the list.
 * <p>
 * A check, a make and a replace examine the body with the same rules for the sender. The sender needs the access level
 * {@code execute} on the connector of each node, which the connector feature examines with 1 query for all nodes, and on
 * each global variable that a node names. The feature of the global variables examines it with 1 query for all names, and
 * also tells if its workflow limit has the workflow, if a global variable is secret and for which addresses, and if the
 * path of a reference finds something. A new workflow has no workflow key yet, so each workflow limit refuses it. A node
 * with another connector or global variable, one with a global variable whose workflow limit does not have the workflow,
 * and a secret at a place or for an address that is not permitted, is an error. The 1 exception is a node without a
 * change: a replace, and a check of a body with a workflow key, compare the nodes with the stored workflow, and such a
 * node gives a warning. But when a sender who is not the owner changes the order or a node, a connector and a global
 * variable that the sender cannot use are an error at each node, because a run uses them with the access levels of the
 * owner. A reference to the headers of a node with a secret is an error at each node. A path that finds nothing, and a
 * credential header with a global variable that is not secret, give a warning at each node.
 * <p>
 * A placeholder in an expression names a public item of the connector of its node. The connector feature gives the public
 * items among these names with 2 queries for all nodes, only for a connector with {@code execute}, and also for a sender
 * without an access level on the invoker. Another name, and a placeholder in a node without a connector, is an error, and
 * at a node without a change a warning for each sender.
 * <p>
 * A setting above an admin limit is an error in a check, a make and a replace. The 1 exception is a choice without a
 * change: a replace, and a check of a body with a workflow key, compare each choice with the stored one, and such a choice
 * gives a warning.
 * <p>
 * The script engine of the installation examines the code of each script in a new or changed node, after all other rules
 * and before the write. Only a few codes get a check at the same time, and only 1 request of the sender at a time checks
 * its scripts ({@link ScriptPlaces}). When a request waits too long, the check, the make and the replace end with
 * {@link ScriptsBusyException}, and core keeps nothing. An installation without a script engine, as in the cloud mode,
 * refuses a new or changed script. A read examines no code.
 * <p>
 * A make and a replace keep only a workflow without an error. Core measures the draft in the form of the database before
 * the write, so a workflow that is too large for a document has its own result and is no error of the database. The
 * unique index of the database decides if the workflow name is in use, so that of 2 writes with the same name at the
 * same time only 1 keeps its workflow. Core keeps the draft as the OpenCelium user built it: it adds no default value,
 * and it only removes the layout of an alias that no node has. Of the settings, it keeps only the choices. The document
 * also gets the names of the global variables that the nodes name, so that the feature of the global variables finds the
 * workflows that use one ({@link WorkflowFacts}).
 * <p>
 * Each operation on 1 workflow finds it with the access condition of the access control, and then asks the access control
 * for the access level that the operation needs. A workflow key that no workflow of the current tenant has and a workflow
 * without access for the OpenCelium user give the same result. The access control refuses an access level that is too low.
 * <p>
 * A replace, and a check of a body with a workflow key, need the access level edit. A replace is 1 conditional update with
 * the access condition for this access level, the revision number that the caller read and the owner of the examination, so
 * core keeps the full change or nothing. When it matches nothing, a new read of the access tells if the workflow is gone,
 * the access level is too low now, or another write changed the workflow. The workflow keeps its workflow key, its owner
 * and its ACL entries. The nodes of a replace stay after the session JWT of the sender expires. Thus the service asks the
 * access control for the stored sender, at the first check and again directly before the update: a deleted sender is
 * refused, also the owner, and a sender who is not the owner must also be a confirmed sender. A check keeps nothing, so
 * it does not ask for the stored sender.
 * <p>
 * A read needs the access level view, and the read form shows the access level of the reader. An access level on the
 * workflow gives none on its connectors and its global variables. The read calculates the warnings again, because core does
 * not keep them. A node with a connector or a global variable that the reader cannot use at the time of the read gives a
 * warning: the reader can have access to the workflow only, and the access can change after the save. An expression with
 * the name of an item that is no public item any more gives a warning too, and also a choice above an admin limit that an
 * installation admin lowered after the save. The read does not look for errors, because the save found none.
 * <p>
 * The read form also has the applied settings, which the next run of the workflow uses. Core does not keep them: a make, a
 * read and a replace each calculate them from the choices and from the admin settings at that time. Each operation reads
 * the admin settings 1 time, for the examination and for the applied settings, so the 2 always agree. A make and a
 * replace read them before the write, so an unreadable admin setting stops the save and core keeps nothing.
 * <p>
 * A delete needs the access level delete. It asks the access control with the owner and the ACL entries of the workflow,
 * and the delete of the database examines the access level again. When that deletes nothing, a new read of the access
 * tells if the workflow is gone or the access level is too low now. None of these reads the draft.
 * <p>
 * The list of an OpenCelium user has the workflows that the user owns and those with an ACL entry for the user or for each
 * OpenCelium user, also for the tenant admin. The list of each workflow of the tenant is {@link #listAll}. Both lists ask
 * the access control for the access level of each entry, so that a list never shows a workflow that a read refuses.
 * <p>
 * The service is also the {@link SharedResource} of the workflows: the share service reads and replaces the owner and the
 * stored ACL entries through it, and each of the 2 operations asks the access control for the access level admin. A
 * workflow accepts each access level in an ACL entry.
 * <p>
 * The operation {@link #check} is public, because the part {@code check} uses it. The operations
 * {@link #revisionForChange}, {@link #findForChange} and {@link #replace} are public, because the part {@code edit} uses
 * them. The operations of {@link SharedResource} are public, because the part {@code access} gives this service to the
 * share service. The other operations are for the endpoints of this part.
 */
@Service
public class WorkflowService implements SharedResource {

	private static final long FIRST_REVISION = 1;

	/** The number of random bytes of a workflow key: 128 bits. */
	private static final int KEY_BYTES = 16;

	/**
	 * The source of the workflow keys. The key gives no access and holds no secret, but the next key must not be
	 * guessable from the last one, so that a workflow key shows nothing about another make.
	 */
	private static final SecureRandom RANDOM = new SecureRandom();

	private static final Base64.Encoder KEY_FORM = Base64.getUrlEncoder().withoutPadding();

	private final WorkflowRepository workflows;

	private final UsernameLookup users;

	private final ResourceAccess access;

	private final UsableConnectors connectors;

	private final GlobalVariableFacts globalVariables;

	private final AppliedSettingsService appliedSettings;

	private final ScriptPlaces scriptPlaces;

	WorkflowService(WorkflowRepository workflows, UsernameLookup users, ResourceAccess access,
			UsableConnectors connectors, GlobalVariableFacts globalVariables, AppliedSettingsService appliedSettings,
			ScriptPlaces scriptPlaces) {
		this.workflows = workflows;
		this.users = users;
		this.access = access;
		this.connectors = connectors;
		this.globalVariables = globalVariables;
		this.appliedSettings = appliedSettings;
		this.scriptPlaces = scriptPlaces;
	}

	/**
	 * Examines a workflow as a save of the sender does, and keeps nothing. Without a value in the field
	 * {@value WorkflowRules#KEY} of the body, the examination is that of a make. With one, it is that of a replace of the
	 * workflow with this workflow key.
	 *
	 * @param sender the OpenCelium user who sends the workflow
	 * @param body   the body of the workflow, not examined yet
	 * @return the errors and the warnings of the workflow; no error when the save would keep it, apart from its name and
	 *         its size in the database. Nothing when the value of the field {@value WorkflowRules#KEY} is not the key of a
	 *         workflow of the current tenant, also when it is no text, and when the sender has no access to the workflow,
	 *         so that the caller cannot tell these cases apart.
	 * @throws ResourceAccessDeniedException when the access level of the sender on the workflow is below
	 *                                       {@link AccessLevel#EDIT}
	 * @throws IllegalStateException         when a stored ACL entry or a stored value of the workflow, or of a global
	 *                                       variable that the body names, an item of the invoker of a connector or the
	 *                                       value of an admin setting is unreadable
	 * @throws ScriptsBusyException          when the scripts of the body got no check in time
	 */
	public Optional<CheckResponse> check(UserPrincipal sender, WorkflowBody body) {
		return switch (body.fields().get(WorkflowRules.KEY)) {
			case null -> Optional.of(examineNew(sender, body, appliedSettings.adminSettings()).toResponse());
			case String key -> findWithLevel(sender, key, AccessLevel.EDIT)
				.map(stored -> examineChange(sender, body, stored, appliedSettings.adminSettings()).toResponse());
			default -> Optional.empty();
		};
	}

	/**
	 * Makes a new workflow without an ACL entry.
	 *
	 * @param owner the OpenCelium user who makes the workflow; its owner
	 * @param body  the body of the make, not examined yet
	 * @return what the make did; core keeps nothing for each result other than {@link MakeResult.Made}
	 * @throws IllegalStateException when the owner is no user of the current tenant, or when a stored ACL entry or a stored
	 *                               value of a global variable that the body names, an item of the invoker of a connector or
	 *                               the value of an admin setting is unreadable; core keeps nothing
	 * @throws ScriptsBusyException  when the scripts of the body got no check in time; core keeps nothing
	 */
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
		String username = usernameOf(owner.userId());
		if (username == null) {
			throw new IllegalStateException("The owner of the make is no user of the current tenant.");
		}
		WorkflowDocument workflow = new WorkflowDocument(newKey(), owner.tenantId().value(), owner.userId(),
				fields.name(), WorkflowDocument.nameKeyOf(fields.name()), fields.description(),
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

	/**
	 * Reads 1 workflow of the current tenant for an OpenCelium user with an access level on it.
	 *
	 * @param reader the OpenCelium user who reads
	 * @param key    the workflow key
	 * @return the read form with the access level of the reader and the revision number; nothing when no workflow of the
	 *         current tenant has the key and when the reader has no access to it, so that the caller cannot tell the 2
	 *         cases apart
	 * @throws IllegalStateException when a stored ACL entry or a stored value of the workflow, or of a global variable
	 *                               that the workflow names, an item of the invoker of a connector or the value of an admin
	 *                               setting is unreadable
	 */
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
	 * Reads the revision number of 1 workflow of the current tenant before a change, and examines if the sender can change
	 * the workflow. The draft stays in the database, so that a refused change costs no read of a large workflow.
	 *
	 * @param sender the OpenCelium user who changes the workflow
	 * @param key    the workflow key
	 * @return the stored revision number; nothing when no workflow of the current tenant has the key and when the sender
	 *         has no access to it, so that the caller cannot tell the 2 cases apart
	 * @throws ResourceAccessDeniedException when the access level of the sender on the workflow is below
	 *                                       {@link AccessLevel#EDIT}, and for a sender who is not the owner and is no
	 *                                       confirmed sender, as
	 *                                       {@link ResourceAccess#requireConfirmedSender(String, AccessRule)} says
	 * @throws org.springframework.security.core.AuthenticationException when the sender has a sufficient access level and
	 *                                       was deleted after its login, also when it is the owner, as
	 *                                       {@link ResourceAccess#requireStoredSender} says
	 * @throws IllegalStateException         when a stored ACL entry of the workflow is unreadable
	 */
	public OptionalLong revisionForChange(UserPrincipal sender, String key) {
		Optional<WorkflowAccessRevision> stored = findAccessRevision(sender, key, AccessLevel.EDIT);
		stored.ifPresent(found -> requireStoredSenderForChange(sender, found.rule()));
		return stored.stream().mapToLong(WorkflowAccessRevision::revision).findFirst();
	}

	/**
	 * Reads 1 workflow of the current tenant before a change of some of its parts. The result has only the fields that a
	 * change can give, so the read calculates no warning and asks for no connector.
	 *
	 * @param sender the OpenCelium user who changes the workflow
	 * @param key    the workflow key
	 * @return the stored workflow with its revision number; nothing when no workflow of the current tenant has the key and
	 *         when the sender has no access to it, so that the caller cannot tell the 2 cases apart
	 * @throws ResourceAccessDeniedException when the access level of the sender on the workflow is below
	 *                                       {@link AccessLevel#EDIT}
	 * @throws IllegalStateException         when a stored ACL entry or a stored value of the workflow is unreadable
	 */
	public Optional<WorkflowForChange> findForChange(UserPrincipal sender, String key) {
		return findWithLevel(sender, key, AccessLevel.EDIT).map(stored -> {
			Map<String, Object> fields = new LinkedHashMap<>();
			fields.put(WorkflowRules.NAME, stored.name());
			fields.put(WorkflowRules.DESCRIPTION, stored.description());
			fields.put(WorkflowRules.SETTINGS, stored.settings().toSettings().toFields());
			fields.put(WorkflowRules.DRAFT, stored.draft().toDraft());
			return new WorkflowForChange(new WorkflowBody(fields), stored.revision());
		});
	}

	/**
	 * Replaces 1 workflow of the current tenant. The examination compares the settings, the nodes and the order with the
	 * stored workflow of the given revision number.
	 *
	 * @param sender   the OpenCelium user who changes the workflow
	 * @param key      the workflow key
	 * @param revision the revision number that the caller read
	 * @param body     the body of the change, not examined yet
	 * @return what the replace did; core keeps nothing for each result other than {@link ReplaceResult.Replaced}
	 * @throws ResourceAccessDeniedException as for {@link #revisionForChange}, also when the access level or the stored
	 *                                       sender changed during the replace; core keeps nothing
	 * @throws org.springframework.security.core.AuthenticationException as for {@link #revisionForChange}, also when the
	 *                                       sender was deleted during the replace; core keeps nothing
	 * @throws IllegalStateException         when a stored ACL entry or a stored value of the workflow, or of a global
	 *                                       variable that the body names, an item of the invoker of a connector or the
	 *                                       value of an admin setting is unreadable; core keeps nothing
	 * @throws ScriptsBusyException          when the scripts of the body got no check in time; core keeps nothing
	 */
	public ReplaceResult replace(UserPrincipal sender, String key, long revision, WorkflowBody body) {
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
		requireStoredSenderForChange(sender, ruleOf(stored));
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

	/**
	 * Deletes 1 workflow of the current tenant.
	 *
	 * @param sender the OpenCelium user who deletes
	 * @param key    the workflow key
	 * @return {@code true} when the service deleted the workflow; {@code false} when no workflow of the current tenant
	 *         has the key and when the sender has no access to it, so that the caller cannot tell the 2 cases apart
	 * @throws ResourceAccessDeniedException when the access level of the sender on the workflow is below
	 *                                       {@link AccessLevel#DELETE}, also when it dropped below it during the delete;
	 *                                       the service deletes nothing
	 * @throws IllegalStateException         when a stored ACL entry of the workflow is unreadable
	 */
	boolean delete(UserPrincipal sender, String key) {
		if (findAccessRevision(sender, key, AccessLevel.DELETE).isEmpty()) {
			return false;
		}
		boolean deleted = workflows.deleteWithAccessByKey(sender.userId(), key);
		if (!deleted) {
			// Throws when the access level of the sender dropped below delete after the first read.
			findAccessRevision(sender, key, AccessLevel.DELETE);
		}
		return deleted;
	}

	/**
	 * Lists the workflows of the OpenCelium user: those that it owns, and those with an ACL entry for it or for each
	 * OpenCelium user. The tenant admin gets this list too, and not each workflow of the tenant. The order is the order of
	 * the workflow names, not case-sensitive, then the order of the usernames of the owners. A workflow whose owner is no
	 * user of the current tenant has no username, and it comes after the workflows with the same name and a username.
	 *
	 * @param reader the OpenCelium user who lists
	 * @return the entries of the list, each with the access level of the OpenCelium user; empty when the OpenCelium user
	 *         has no workflow
	 * @throws IllegalStateException when a stored ACL entry of a workflow of the list is unreadable
	 */
	List<WorkflowListItem> list(UserPrincipal reader) {
		return itemsOf(reader, workflows.findListedSummaries(reader.userId()));
	}

	/**
	 * Lists each workflow of the current tenant, of each owner, for the tenant admin, in the order of {@link #list}.
	 * The endpoint lets no other OpenCelium user call it. The read also has the access condition of the access control,
	 * which matches each workflow for the tenant admin only.
	 *
	 * @param reader the tenant admin who lists
	 * @return the entries for the workflows of the current tenant; empty when the tenant has none
	 * @throws IllegalStateException when a stored ACL entry of a workflow of the tenant is unreadable
	 */
	List<WorkflowListItem> listAll(UserPrincipal reader) {
		return itemsOf(reader, workflows.findSummariesWithAccess(reader.userId()));
	}

	/**
	 * Reads the owner and the stored ACL entries of the workflow, of any owner in the current tenant, for the share service.
	 * The read asks the access control for the access level {@link AccessLevel#ADMIN} of the sender.
	 */
	@Override
	public Optional<StoredAcl> readAcl(UserPrincipal sender, String key) {
		return workflows.findStoredAclWithAccessByKey(sender.userId(), key)
			.filter(stored -> access.require(sender.userId(), stored.rule(), AccessLevel.ADMIN).isPresent());
	}

	/**
	 * Replaces the stored ACL entries of the workflow for the share service, with the access condition for the access level
	 * {@link AccessLevel#ADMIN}, so a sender whose access level drops after the read writes nothing.
	 */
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

	/**
	 * The entries in the order of the list, with 1 query for the usernames of all owners. The workflow key gives a fixed
	 * order to 2 workflows with the same name and without a username.
	 */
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

	/** Examines a workflow that is not stored yet: each of its nodes is new, and it has no workflow key. */
	private CheckResult examineNew(UserPrincipal sender, WorkflowBody body, AdminSettings adminSettings) {
		return scriptPlaces.examine(sender, scriptEngine -> WorkflowRules.examineNew(body, adminSettings,
				usableBy(sender), publicItemsFor(sender), factsFor(sender, null), scriptEngine));
	}

	/** Examines a workflow that takes the place of the stored one. */
	private CheckResult examineChange(UserPrincipal sender, WorkflowBody body, WorkflowDocument stored,
			AdminSettings adminSettings) {
		StoredDraft draft = stored.draft();
		return scriptPlaces.examine(sender,
				scriptEngine -> WorkflowRules.examine(body, stored.settings().toSettings(), draft.toNodes(),
						draft.toOrder(), isOwner(sender, stored.owner()), adminSettings, usableBy(sender),
						publicItemsFor(sender), factsFor(sender, stored.id()), scriptEngine));
	}

	/** The question of the rules for the connectors that the OpenCelium user can use in a node. */
	private UnaryOperator<Set<String>> usableBy(UserPrincipal user) {
		return keys -> connectors.keysWithExecute(user, keys);
	}

	/** The question of the rules for the public items that the expressions of the nodes name, for the OpenCelium user. */
	private UnaryOperator<Map<String, Set<String>>> publicItemsFor(UserPrincipal user) {
		return namesByConnector -> connectors.publicItemsWithExecute(user, namesByConnector);
	}

	/**
	 * The question of the rules for the facts of the global variables that the nodes name, for the OpenCelium user.
	 *
	 * @param workflowKey the key of the workflow, for the workflow limits; {@code null} for a new workflow
	 */
	private BiFunction<Map<String, Set<ReferencePath>>, Set<String>, Map<String, VariableFacts>> factsFor(
			UserPrincipal user, String workflowKey) {
		return (pathsByName, addresses) -> globalVariables.factsOf(user, workflowKey, pathsByName, addresses);
	}

	/**
	 * @param needed the access level that the operation needs
	 * @return the workflow; nothing for an unknown workflow key and for a workflow without access for the user
	 * @throws ResourceAccessDeniedException when the access level of the user on the workflow is below the needed one
	 */
	private Optional<WorkflowDocument> findWithLevel(UserPrincipal user, String key, AccessLevel needed) {
		return workflows.findWithAccessByKey(user.userId(), key)
			.filter(stored -> access.require(user.userId(), ruleOf(stored), needed).isPresent());
	}

	/** The access and the revision number of the workflow that {@link #findWithLevel} finds, without its draft. */
	private Optional<WorkflowAccessRevision> findAccessRevision(UserPrincipal user, String key, AccessLevel needed) {
		return workflows.findAccessRevisionWithAccessByKey(user.userId(), key)
			.filter(stored -> access.require(user.userId(), stored.rule(), needed).isPresent());
	}

	/**
	 * Asks the access control for the stored sender of a change, because a node of the change stays after the session JWT of
	 * the sender expires. A deleted sender is refused, also the owner: the delete of an OpenCelium user gives its workflows
	 * to a new owner, so each run would use a node of the deleted owner with the access levels of the new owner. A lock and
	 * a removed role do not refuse the owner, whose access level does not come from a role. Each other sender must be a
	 * confirmed sender.
	 */
	private void requireStoredSenderForChange(UserPrincipal sender, AccessRule rule) {
		access.requireConfirmedSender(sender.userId(), rule);
	}

	private static boolean isOwner(UserPrincipal user, String owner) {
		return user.userId().equals(owner);
	}

	/** @return the current username; {@code null} when the current tenant has no user with the ID */
	private String usernameOf(String userId) {
		return users.usernamesOf(Set.of(userId)).get(userId);
	}

	private static AccessRule ruleOf(WorkflowDocument stored) {
		return StoredAclMapping.toRule(stored.owner(), stored.acl());
	}

	/**
	 * The read form for an OpenCelium user whose access level on the workflow the caller examined, or who made the workflow.
	 *
	 * @param username      the current username of the owner; {@code null} when the current tenant has no user with its ID
	 * @param adminSettings the values of the admin settings, for the applied settings
	 */
	private WorkflowView viewOf(UserPrincipal user, WorkflowDocument stored, Map<String, Object> draft, String username,
			AdminSettings adminSettings, CheckResult check) {
		AccessLevel level = access.levelOf(user.userId(), ruleOf(stored)).orElseThrow();
		WorkflowSettings settings = stored.settings().toSettings();
		return new WorkflowView(stored.id(), stored.name(), stored.description(), username, level, settings,
				appliedSettings.applied(settings, adminSettings), draft, check.toResponse().warnings(),
				stored.revision());
	}

	private static String newKey() {
		byte[] bytes = new byte[KEY_BYTES];
		RANDOM.nextBytes(bytes);
		return KEY_FORM.encodeToString(bytes);
	}

}
