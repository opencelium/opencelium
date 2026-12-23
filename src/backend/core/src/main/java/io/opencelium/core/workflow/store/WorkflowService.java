package io.opencelium.core.workflow.store;

import java.security.SecureRandom;
import java.util.Base64;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import io.opencelium.common.acl.AccessLevel;
import io.opencelium.common.acl.AccessRule;
import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.authz.ResourceAccess;
import io.opencelium.core.authz.StoredAclMapping;
import io.opencelium.core.connector.nodes.UsableConnectors;
import io.opencelium.core.user.UsernameLookup;
import io.opencelium.core.workflow.rules.CheckResult;
import io.opencelium.core.workflow.rules.WorkflowRules;
import io.opencelium.core.workflow.shared.CheckResponse;
import io.opencelium.core.workflow.shared.WorkflowBody;
import io.opencelium.core.workflow.shared.WorkflowView;

/**
 * The workflows of an OpenCelium user: the check of a workflow without a save, the make, the read and the delete of 1
 * workflow, and the list.
 * <p>
 * A check and a make examine the body with the same rules for the sender. The sender needs the access level
 * {@code execute} on the connector of each node, which the connector feature examines with 1 query for all nodes. A node
 * with another connector is an error.
 * <p>
 * A make keeps only a workflow without an error. Core measures the draft in the form of the database before the write,
 * so a workflow that is too large for a document has its own result and is no error of the database. The unique index
 * of the database decides if the workflow name is in use, so that of 2 makes with the same name at the same time only 1
 * keeps its workflow. Core keeps the draft as the OpenCelium user built it: it adds no default value, and it only
 * removes the layout of an alias that no node has.
 * <p>
 * A read finds the workflow with the access condition of the access control, and then asks the access control for the
 * access level admin: only the owner and the tenant admin use a workflow. A workflow key that no workflow of the
 * current tenant has and a workflow without access for the reader give the same result. The read calculates the
 * warnings again, because core does not keep them. A node with a connector that the reader cannot use at the time of the
 * read gives a warning: the access to a connector can change after the save. The read does not look for errors, because
 * the save found none.
 * <p>
 * A delete needs the access level admin too. It asks the access control with the owner and the ACL entries of the
 * workflow, and the delete of the database examines the access level again. Both leave the draft in the database.
 * <p>
 * The list of an OpenCelium user has the workflows that the user owns, also for the tenant admin. The list of each
 * workflow of the tenant is {@link #listAll}.
 * <p>
 * The operation {@link #check} is public, because the part {@code check} uses it. The other operations are for the
 * endpoints of this part.
 */
@Service
public class WorkflowService {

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

	WorkflowService(WorkflowRepository workflows, UsernameLookup users, ResourceAccess access,
			UsableConnectors connectors) {
		this.workflows = workflows;
		this.users = users;
		this.access = access;
		this.connectors = connectors;
	}

	/**
	 * Examines a workflow as a make of the sender does, and keeps nothing.
	 *
	 * @param sender the OpenCelium user who sends the workflow
	 * @param body   the body of the workflow, not examined yet
	 * @return the errors and the warnings of the workflow; no error when a make would keep it, apart from its name and
	 *         its size in the database
	 */
	public CheckResponse check(UserPrincipal sender, WorkflowBody body) {
		return examine(sender, body).toResponse();
	}

	/**
	 * Makes a new workflow without an ACL entry.
	 *
	 * @param owner the OpenCelium user who makes the workflow; its owner
	 * @param body  the body of the make, not examined yet
	 * @return what the make did; core keeps nothing for each result other than {@link MakeResult.Made}
	 * @throws IllegalStateException when the owner is no user of the current tenant; core keeps nothing
	 */
	MakeResult make(UserPrincipal owner, WorkflowBody body) {
		CheckResult check = examine(owner, body);
		if (!check.errors().isEmpty()) {
			return new MakeResult.Invalid(check);
		}
		WorkflowFields fields = WorkflowFields.of(body);
		StoredDraft draft = StoredDraft.of(fields.draft());
		if (!draft.fitsIntoADocument()) {
			return new MakeResult.TooLarge();
		}
		String username = usernameOf(owner.userId());
		if (username == null) {
			throw new IllegalStateException("The owner of the make is no user of the current tenant.");
		}
		WorkflowDocument workflow = new WorkflowDocument(newKey(), owner.tenantId().value(), owner.userId(),
				fields.name(), WorkflowDocument.nameKeyOf(fields.name()), fields.description(), draft.nodes(),
				draft.order(), draft.layout(), List.of(), FIRST_REVISION);
		try {
			workflows.insert(workflow);
		}
		catch (DuplicateKeyException inUse) {
			return new MakeResult.NameInUse();
		}
		return new MakeResult.Made(viewOf(workflow, draft.toDraft(), username, check));
	}

	/**
	 * Reads 1 workflow of the current tenant for its owner or for the tenant admin.
	 *
	 * @param reader the OpenCelium user who reads
	 * @param key    the workflow key
	 * @return the read form with the revision number; nothing when no workflow of the current tenant has the key and
	 *         when the reader has no access to it, so that the caller cannot tell the 2 cases apart
	 * @throws IllegalStateException when a stored ACL entry or a stored value of the workflow is unreadable
	 */
	Optional<WorkflowView> read(UserPrincipal reader, String key) {
		return workflows.findWithAccessByKey(reader.userId(), key)
			.filter(stored -> access.require(reader.userId(), ruleOf(stored), AccessLevel.ADMIN).isPresent())
			.map(stored -> {
				Map<String, Object> draft = stored.draft().toDraft();
				CheckResult check = WorkflowRules.warningsOf(
						new WorkflowBody(Map.of(WorkflowRules.NAME, stored.name(), WorkflowRules.DRAFT, draft)),
						keys -> connectors.keysWithExecute(reader, keys));
				return viewOf(stored, draft, usernameOf(stored.owner()), check);
			});
	}

	/**
	 * Deletes 1 workflow of the current tenant for its owner or for the tenant admin.
	 *
	 * @param sender the OpenCelium user who deletes
	 * @param key    the workflow key
	 * @return {@code true} when the service deleted the workflow; {@code false} when no workflow of the current tenant
	 *         has the key and when the sender has no access to it, so that the caller cannot tell the 2 cases apart
	 * @throws IllegalStateException when a stored ACL entry of the workflow is unreadable
	 */
	boolean delete(UserPrincipal sender, String key) {
		boolean permitted = workflows.findAccessRuleWithAccessByKey(sender.userId(), key)
			.flatMap(rule -> access.require(sender.userId(), rule, AccessLevel.ADMIN))
			.isPresent();
		return permitted && workflows.deleteWithAccessByKey(sender.userId(), key);
	}

	/**
	 * Lists the workflows that the OpenCelium user owns. The tenant admin gets this list too, and not each workflow of
	 * the tenant. The order is the order of the workflow names, not case-sensitive, then the order of the usernames of
	 * the owners. A workflow whose owner is no user of the current tenant has no username, and it comes after the
	 * workflows with the same name and a username.
	 *
	 * @param reader the OpenCelium user who lists
	 * @return the entries of the list; empty when the OpenCelium user owns no workflow
	 */
	List<WorkflowListItem> list(UserPrincipal reader) {
		return itemsOf(workflows.findSummariesOfOwner(reader.userId()));
	}

	/**
	 * Lists each workflow of the current tenant, of each owner, for the tenant admin, in the order of {@link #list}.
	 * The endpoint lets no other OpenCelium user call it. The read also has the access condition of the access control,
	 * which matches each workflow for the tenant admin only.
	 *
	 * @param reader the tenant admin who lists
	 * @return the entries for the workflows of the current tenant; empty when the tenant has none
	 */
	List<WorkflowListItem> listAll(UserPrincipal reader) {
		return itemsOf(workflows.findSummariesWithAccess(reader.userId()));
	}

	/**
	 * The entries in the order of the list, with 1 query for the usernames of all owners. The workflow key gives a fixed
	 * order to 2 workflows with the same name and without a username.
	 */
	private List<WorkflowListItem> itemsOf(List<WorkflowSummary> summaries) {
		Map<String, String> usernames = users
			.usernamesOf(summaries.stream().map(WorkflowSummary::owner).collect(Collectors.toSet()));
		return summaries.stream()
			.sorted(Comparator.comparing(WorkflowSummary::nameKey)
				.thenComparing(summary -> usernames.get(summary.owner()),
						Comparator.nullsLast(Comparator.naturalOrder()))
				.thenComparing(WorkflowSummary::key))
			.map(summary -> WorkflowListItem.of(summary, usernames.get(summary.owner())))
			.toList();
	}

	private CheckResult examine(UserPrincipal sender, WorkflowBody body) {
		return WorkflowRules.examine(body, keys -> connectors.keysWithExecute(sender, keys));
	}

	private static AccessRule ruleOf(WorkflowDocument stored) {
		return StoredAclMapping.toRule(stored.owner(), stored.acl());
	}

	/** @return the current username; {@code null} when the current tenant has no user with the ID */
	private String usernameOf(String userId) {
		return users.usernamesOf(Set.of(userId)).get(userId);
	}

	private static WorkflowView viewOf(WorkflowDocument stored, Map<String, Object> draft, String username,
			CheckResult check) {
		return new WorkflowView(stored.id(), stored.name(), stored.description(), username, draft,
				check.toResponse().warnings(), stored.revision());
	}

	private static String newKey() {
		byte[] bytes = new byte[KEY_BYTES];
		RANDOM.nextBytes(bytes);
		return KEY_FORM.encodeToString(bytes);
	}

}
