package io.opencelium.core.variables.store;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import java.util.stream.Collectors;

import org.bson.Document;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

import io.opencelium.common.acl.AccessLevel;
import io.opencelium.common.acl.AccessRule;
import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.authz.ResourceAccess;
import io.opencelium.core.authz.RunOwner;
import io.opencelium.core.authz.StoredAclMapping;
import io.opencelium.core.share.SharedResource;
import io.opencelium.core.share.StoredAcl;
import io.opencelium.core.tenant.json.StoredJson;
import io.opencelium.core.user.UsernameLookup;
import io.opencelium.core.variables.shared.FieldRules;
import io.opencelium.core.variables.shared.GlobalVariableBody;
import io.opencelium.core.variables.shared.GlobalVariableFields;
import io.opencelium.core.variables.shared.GlobalVariableView;
import io.opencelium.core.variables.store.GlobalVariableRepository.NameAndOwner;
import io.opencelium.core.variables.use.GlobalVariableUseCheck;
import io.opencelium.core.variables.use.GlobalVariableUses;
import io.opencelium.core.variables.use.WorkflowKeyAccess;

@Service
public class GlobalVariableService implements SharedResource {

	static final int LISTED_VALUE_MAX_BYTES = 1_024;

	/**
	 * The list has no pages, so 1 owner must not fill it without a limit. The limit is not exact: makes at the same
	 * time and the delete of another OpenCelium user can give an owner more.
	 */
	static final int MAX_OF_AN_OWNER = 500;

	private static final long FIRST_REVISION = 1;

	private static final int KEY_BYTES = 16;

	/** The next key must not be guessable from the last one, so that a key shows nothing about another make. */
	private static final SecureRandom RANDOM = new SecureRandom();

	private static final Base64.Encoder KEY_FORM = Base64.getUrlEncoder().withoutPadding();

	private final GlobalVariableRepository variables;

	private final GlobalVariableSecrets secrets;

	private final UsernameLookup users;

	private final ResourceAccess access;

	private final GlobalVariableUseCheck use;

	private final WorkflowKeyAccess workflowAccess;

	private final JsonMapper json;

	GlobalVariableService(GlobalVariableRepository variables, GlobalVariableSecrets secrets, UsernameLookup users,
			ResourceAccess access, GlobalVariableUseCheck use, WorkflowKeyAccess workflowAccess, JsonMapper json) {
		this.variables = variables;
		this.secrets = secrets;
		this.users = users;
		this.access = access;
		this.use = use;
		this.workflowAccess = workflowAccess;
		this.json = json;
	}

	MakeResult make(UserPrincipal owner, GlobalVariableBody body) {
		MakeFields fields = MakeFields.examine(body);
		if (!fields.errors().isEmpty()) {
			return new MakeResult.Invalid(fields.errors());
		}
		String username = usernameOf(owner.userId());
		if (username == null) {
			throw new IllegalStateException("The owner of the make is no user of the current tenant.");
		}
		if (fields.workflows() != null && !workflowAccess.keysWithoutAccess(owner, fields.workflows()).isEmpty()) {
			return new MakeResult.UnknownWorkflow();
		}
		if (variables.countOfOwner(owner.userId()) >= MAX_OF_AN_OWNER) {
			return new MakeResult.TooMany();
		}
		String key = randomId();
		String secretId = fields.secret() ? secrets.keep(owner.tenantId(), (String) fields.value()) : null;
		GlobalVariableDocument variable = new GlobalVariableDocument(key, owner.tenantId().value(), owner.userId(),
				fields.name(), GlobalVariableDocument.nameKeyOf(fields.name()),
				fields.secret() ? null : fields.value(), randomId(), secretId, fields.addresses(),
				fields.description(), fields.workflows(), List.of(), FIRST_REVISION);
		try {
			variables.insert(variable);
		}
		catch (DuplicateKeyException inUse) {
			// Only here: after another error the database can have applied the write that names the new secret.
			secrets.delete(owner.tenantId(), key, secretId);
			return new MakeResult.NameInUse();
		}
		AccessLevel level = access.levelOf(owner.userId(), ruleOf(variable)).orElseThrow();
		return new MakeResult.Made(viewOf(variable, username, level));
	}

	Optional<GlobalVariableView> read(UserPrincipal reader, String key) {
		return findWithLevel(reader, key, AccessLevel.VIEW).map(stored -> viewFor(reader, stored));
	}

	public Optional<GlobalVariableView> readForChange(UserPrincipal sender, String key) {
		return findForChange(sender, key).map(stored -> viewFor(sender, stored));
	}

	/**
	 * The caller must examine {@code fields} against this revision number first: this method refuses no missing value,
	 * also for a new address, which then gets the stored secret. {@code givesValue} must be true for another value than
	 * the stored one: else a connector sends the token of the old value.
	 */
	public UpdateResult update(UserPrincipal sender, String key, long revision, GlobalVariableFields fields,
			boolean givesValue) {
		// Again, and before the new secret: an HTTP client can hold back its body, and the lock of the sender can come in
		// the meantime. The condition of the update examines only the access level.
		if (findForChange(sender, key).isEmpty()) {
			return new UpdateResult.NotFound();
		}
		boolean hasNewSecret = fields.secret() && !fields.keepsSecret();
		// The new secret comes before the update, and the replaced one goes after it: a failure in between must not
		// leave a reference to a secret that is gone.
		String newSecretId = hasNewSecret ? secrets.keep(sender.tenantId(), (String) fields.value()) : null;
		Optional<GlobalVariableDocument> before;
		try {
			before = variables.updateWithAccessByKey(sender.userId(), key, revision, fields, newSecretId,
					givesValue ? randomId() : null);
		}
		catch (DuplicateKeyException inUse) {
			// Only here: after another error the database can have applied the write that names the new secret.
			secrets.delete(sender.tenantId(), key, newSecretId);
			return new UpdateResult.NameInUse();
		}
		if (before.isEmpty()) {
			secrets.delete(sender.tenantId(), key, newSecretId);
			// Throws when the access level of the sender dropped below edit after the read.
			return readForChange(sender, key).isPresent() ? new UpdateResult.RevisionMismatch()
					: new UpdateResult.NotFound();
		}
		if (!fields.keepsSecret()) {
			secrets.delete(sender.tenantId(), key, before.get().secretId());
		}
		return new UpdateResult.Updated(changedViewOf(before.get(), fields, sender));
	}

	List<GlobalVariableListItem> list(UserPrincipal reader) {
		List<ListedVariable> found = new ArrayList<>();
		variables.forEachListed(reader.userId(), stored -> listedOf(reader, stored).ifPresent(found::add));
		return itemsOf(found);
	}

	List<GlobalVariableListItem> listAll(UserPrincipal reader) {
		List<ListedVariable> found = new ArrayList<>();
		variables.forEachOfTheTenant(stored -> listedOf(reader, stored).ifPresent(found::add));
		return itemsOf(found);
	}

	public DeleteResult delete(UserPrincipal sender, String key) {
		// The access comes before the use: a sender who cannot delete the global variable must not learn that a
		// workflow or a connector uses it.
		Optional<NameAndOwner> stored = variables.findForDelete(sender.userId(), key);
		if (stored.isPresent()) {
			access.requireActiveSenderForOwners(sender.userId(), List.of(stored.get().owner()));
			GlobalVariableUses uses = use.usesOf(sender, stored.get().name(), List.of());
			if (!uses.isEmpty()) {
				return new DeleteResult.InUse(uses);
			}
			// A save of a workflow or of a connector at the same time can keep a reference: the next read of the workflow
			// gives a warning for it, and the next use of the connector gives an error.
			Optional<GlobalVariableDocument> deleted = variables.deleteWithAccessByKey(sender.userId(), key);
			if (deleted.isPresent()) {
				secrets.delete(sender.tenantId(), key, deleted.get().secretId());
				return new DeleteResult.Deleted();
			}
		}
		// Throws when the access level of the sender on the global variable is below delete.
		variables.findWithAccessByKey(sender.userId(), key)
			.ifPresent(found -> access.require(sender.userId(), ruleOf(found), AccessLevel.DELETE));
		return new DeleteResult.NotFound();
	}

	/**
	 * Also gives a global variable that the user cannot use, without its value and its addresses, because the check
	 * must know a secret one. The values together can be too large for the memory, so the action must keep no value.
	 */
	public void forEachForCheck(UserPrincipal user, String workflowKey, Set<String> names, boolean withValues,
			Consumer<GlobalVariableForCheck> action) {
		variables.forEachSummaryByNames(names, withValues, stored -> action.accept(forCheck(stored, workflowKey,
				GlobalVariableSummary.canUse(access.levelOf(user.userId(), stored.rule())))));
	}

	/** The values together can be too large for the memory, so the action must limit what it keeps. */
	public void forEachForRun(RunOwner owner, String workflowKey, Collection<String> names,
			Consumer<GlobalVariableForRun> action) {
		// Not Set.copyOf: a person can choose many names with 1 hash code, and only a HashSet stays fast then.
		variables.forEachSummaryByNames(new HashSet<>(names), true, stored -> {
			if (GlobalVariableSummary.canUse(owner.levelOf(stored.rule())) && stored.permits(workflowKey)) {
				action.accept(new GlobalVariableForRun(stored.name(), StoredJson.fromStored(stored.storedValue()),
						stored.secret(), stored.addresses()));
			}
		});
	}

	@Override
	public Optional<StoredAcl> readAcl(UserPrincipal sender, String key) {
		return variables.findStoredAccessByKey(key)
			.filter(stored -> access.require(sender.userId(), stored.rule(), AccessLevel.ADMIN).isPresent());
	}

	@Override
	public boolean replaceAcl(UserPrincipal sender, String key, List<Document> expected, List<Document> entries) {
		return variables.replaceAcl(sender.userId(), key, expected, entries);
	}

	@Override
	public Set<AccessLevel> levels() {
		return EnumSet.allOf(AccessLevel.class);
	}

	@Override
	public String noun() {
		return "global variable";
	}

	private Optional<GlobalVariableDocument> findForChange(UserPrincipal sender, String key) {
		Optional<GlobalVariableDocument> found = findWithLevel(sender, key, AccessLevel.EDIT);
		found.ifPresent(stored -> access.requireActiveSender(sender.userId(), ruleOf(stored)));
		return found;
	}

	private Optional<GlobalVariableDocument> findWithLevel(UserPrincipal user, String key, AccessLevel needed) {
		return variables.findWithAccessByKey(user.userId(), key)
			.filter(stored -> access.require(user.userId(), ruleOf(stored), needed).isPresent());
	}

	private GlobalVariableView viewFor(UserPrincipal reader, GlobalVariableDocument stored) {
		AccessLevel level = access.levelOf(reader.userId(), ruleOf(stored)).orElseThrow();
		return viewOf(stored, usernameOf(stored.owner()), level);
	}

	private static GlobalVariableForCheck forCheck(GlobalVariableSummary stored, String workflowKey, boolean usable) {
		return new GlobalVariableForCheck(stored.name(), usable, usable && stored.permits(workflowKey),
				stored.secret() != null, usable ? stored.addresses() : List.of(),
				usable ? StoredJson.fromStored(stored.storedValue()) : null);
	}

	/** Without a second read, which could show a later change of another request. */
	private GlobalVariableView changedViewOf(GlobalVariableDocument before, GlobalVariableFields fields,
			UserPrincipal sender) {
		AccessLevel level = access.levelOf(sender.userId(), ruleOf(before)).orElseThrow();
		return new GlobalVariableView(before.id(), fields.name(), shownValueOf(fields.secret(), fields.value()),
				fields.description(), fields.workflows(), fields.secret(), fields.addresses(),
				usernameOf(before.owner()), level, before.revision() + 1);
	}

	private List<GlobalVariableListItem> itemsOf(List<ListedVariable> found) {
		Map<String, String> usernames = users
			.usernamesOf(found.stream().map(listed -> listed.fields().owner()).collect(Collectors.toSet()));
		return found.stream()
			.sorted(Comparator.comparing(listed -> listed.fields().nameKey()))
			.map(listed -> listed.toItem(usernames.get(listed.fields().owner())))
			.toList();
	}

	/**
	 * Keeps no large value, because the values of all global variables of a list together can be too large for the
	 * memory.
	 */
	private Optional<ListedVariable> listedOf(UserPrincipal reader, GlobalVariableDocument stored) {
		return access.levelOf(reader.userId(), ruleOf(stored))
			.map(level -> new ListedVariable(stored.withoutValueAndAcl(), listedValueOf(stored), level));
	}

	private String listedValueOf(GlobalVariableDocument stored) {
		String valueJson = json.writeValueAsString(shownValueOf(stored.hasSecret(), stored.value()));
		return valueJson.getBytes(StandardCharsets.UTF_8).length > LISTED_VALUE_MAX_BYTES ? null : valueJson;
	}

	private static AccessRule ruleOf(GlobalVariableDocument stored) {
		return StoredAclMapping.toRule(stored.owner(), stored.acl());
	}

	private String usernameOf(String userId) {
		return users.usernamesOf(Set.of(userId)).get(userId);
	}

	private static GlobalVariableView viewOf(GlobalVariableDocument stored, String username, AccessLevel level) {
		return new GlobalVariableView(stored.id(), stored.name(), shownValueOf(stored.hasSecret(), stored.value()),
				stored.description(), stored.workflows(), stored.hasSecret(), stored.addresses(), username, level,
				stored.revision());
	}

	private static Object shownValueOf(boolean secret, Object value) {
		return secret ? FieldRules.SECRET_MASK : value;
	}

	private static String randomId() {
		byte[] bytes = new byte[KEY_BYTES];
		RANDOM.nextBytes(bytes);
		return KEY_FORM.encodeToString(bytes);
	}

	private record ListedVariable(GlobalVariableDocument fields, String valueJson, AccessLevel level) {

		GlobalVariableListItem toItem(String owner) {
			return new GlobalVariableListItem(fields.id(), fields.name(), valueJson, fields.description(),
					fields.workflows(), fields.hasSecret(), fields.addresses(), owner, level);
		}

		/** Without the value: a log line can show the text of a record. */
		@Override
		public String toString() {
			return "ListedVariable[fields=" + fields + ", level=" + level + "]";
		}

	}

}
