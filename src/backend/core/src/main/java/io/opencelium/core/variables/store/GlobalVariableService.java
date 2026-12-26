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
import io.opencelium.core.authz.ResourceAccessDeniedException;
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
import io.opencelium.core.variables.use.GlobalVariableUse;
import io.opencelium.core.variables.use.UsingWorkflows;
import io.opencelium.core.variables.use.WorkflowKeyAccess;

/**
 * The global variables of a tenant: the make, the read, the change and the delete of 1 global variable, and the list.
 * <p>
 * A make examines each field of the body, and only a body without an error reaches the database. The unique index of
 * the database decides if the name is in use, so that of 2 makes with the same name at the same time only 1 keeps its
 * global variable.
 * <p>
 * A make also counts the global variables of its owner, before it writes a secret: the list has no pages, so 1 owner must
 * not fill it with any number of entries. The global variables of several owners in 1 list have no limit together. Makes
 * at the same time can pass this count together, so an owner can get a few more. An owner also gets more through the
 * delete of another OpenCelium user, which moves the global variables of that user and must not fail. All of them stay
 * usable, and only the next make is refused.
 * <p>
 * The value of a secret global variable is 1 secret of the tenant, and the document holds only its secret ID. No
 * operation decrypts a secret, and each read form shows the mask. A write keeps a new secret before the document that
 * names it. It deletes a new secret when the write of the document keeps nothing or fails, a replaced or removed secret
 * after the change, and the secret of a deleted global variable after the delete. When core stops between 2 of these
 * steps, or the delete of a secret fails, a secret without a global variable stays in the secret storage, and nothing
 * reads it.
 * <p>
 * A read finds the global variable with the access condition of the access control, and then asks the access control
 * for the access level, which the read form shows. A key that no global variable of the current tenant has and a global
 * variable without an access level for the reader give the same result.
 * <p>
 * A list finds the global variables with the list condition of the access control: those that the OpenCelium user owns
 * and those with an ACL entry for it or for each OpenCelium user. The tenant admin gets this list too, and the list of
 * each global variable of the tenant is {@link #listAll}. Both lists ask the access control for the access level of
 * each entry, so that a list never shows a global variable that a read refuses. An entry leaves out a large value, and a
 * list keeps none while it reads, so that a list of many global variables stays small, also in memory.
 * <p>
 * A change and a delete examine the access level in the write of the database itself, so an ACL entry that another
 * request lowers or removes at the same time never lets one of them pass. The write of a change also examines the
 * revision number that its caller read, so that of 2 changes of the same revision only 1 stays, and the unique index
 * decides if the new name is in use.
 * <p>
 * A make with a workflow limit asks {@link WorkflowKeyAccess} for the access of its owner to each workflow of the limit,
 * before it writes a secret. A delete asks {@link GlobalVariableUse} for the workflows that use the global variable, after
 * the examination of the access level, and it deletes nothing while there is one. A save of a workflow at the same time
 * as the delete can keep a reference to the deleted global variable, and the next read of the workflow gives a warning
 * for it.
 * <p>
 * The service is also the {@link SharedResource} of the global variables: the share service reads and replaces the owner
 * and the stored ACL entries through it, and each of the 2 operations asks the access control for the access level
 * {@code admin}. A global variable accepts each access level in an ACL entry.
 * <p>
 * The check of a workflow reads the global variables that the workflow names with {@link #forEachForCheck}. That read also
 * finds a global variable without an access level for the OpenCelium user, because the check must know a secret one. It
 * gives a value and the addresses of a secret only to an OpenCelium user with the access level {@code execute}.
 * <p>
 * The start of a run reads them with {@link #forEachForRun}, for the owner of the workflow. The examination of the access
 * level and of the workflow limit, and the value, come from the same read.
 * <p>
 * The class, {@link #readForChange}, {@link #update} and {@link #delete} are public because the part {@code edit} uses
 * them, {@link #forEachForCheck} is public because the part {@code facts} uses it, and {@link #forEachForRun} is public
 * because the part {@code runs} uses it. The operations of {@link SharedResource} are public, because the part
 * {@code access} gives this service to the share service.
 */
@Service
public class GlobalVariableService implements SharedResource {

	/** The largest size of a value in a list, in bytes of its JSON text: 1 KB. */
	static final int LISTED_VALUE_MAX_BYTES = 1_024;

	/** The largest number of global variables of 1 owner that a make gives. */
	static final int MAX_OF_AN_OWNER = 500;

	private static final long FIRST_REVISION = 1;

	/** The number of random bytes of a global variable key: 128 bits. */
	private static final int KEY_BYTES = 16;

	/**
	 * The source of the keys. The key gives no access and holds no secret, but the next key must not be guessable from
	 * the last one, so that a key shows nothing about another make.
	 */
	private static final SecureRandom RANDOM = new SecureRandom();

	private static final Base64.Encoder KEY_FORM = Base64.getUrlEncoder().withoutPadding();

	private final GlobalVariableRepository variables;

	private final GlobalVariableSecrets secrets;

	private final UsernameLookup users;

	private final ResourceAccess access;

	private final GlobalVariableUse use;

	private final WorkflowKeyAccess workflowAccess;

	private final JsonMapper json;

	/** @param json the JSON writer of the responses, so that a list gives a value in the same form as a read */
	GlobalVariableService(GlobalVariableRepository variables, GlobalVariableSecrets secrets, UsernameLookup users,
			ResourceAccess access, GlobalVariableUse use, WorkflowKeyAccess workflowAccess, JsonMapper json) {
		this.variables = variables;
		this.secrets = secrets;
		this.users = users;
		this.access = access;
		this.use = use;
		this.workflowAccess = workflowAccess;
		this.json = json;
	}

	/**
	 * Makes a new global variable without an ACL entry. For a secret one, the value goes into the secret storage before
	 * the document that names it, and it is deleted again when the write of the document keeps nothing.
	 *
	 * @param owner the OpenCelium user who makes the global variable; its owner
	 * @param body  the body of the make, not examined yet
	 * @return what the make did; core keeps nothing for each result other than {@link MakeResult.Made}
	 * @throws IllegalStateException when the owner is no user of the current tenant; core keeps nothing
	 */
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
		String key = newKey();
		String secretId = fields.secret() ? secrets.keep(owner.tenantId(), (String) fields.value()) : null;
		GlobalVariableDocument variable = new GlobalVariableDocument(key, owner.tenantId().value(), owner.userId(),
				fields.name(), GlobalVariableDocument.nameKeyOf(fields.name()),
				fields.secret() ? null : fields.value(), secretId, fields.addresses(), fields.description(),
				fields.workflows(), List.of(), FIRST_REVISION);
		boolean kept = false;
		try {
			variables.insert(variable);
			kept = true;
		}
		catch (DuplicateKeyException inUse) {
			return new MakeResult.NameInUse();
		}
		finally {
			if (!kept) {
				secrets.delete(owner.tenantId(), key, secretId);
			}
		}
		AccessLevel level = access.levelOf(owner.userId(), ruleOf(variable)).orElseThrow();
		return new MakeResult.Made(viewOf(variable, username, level));
	}

	/**
	 * Reads 1 global variable of the current tenant for an OpenCelium user with an access level on it.
	 *
	 * @param reader the OpenCelium user who reads
	 * @param key    the global variable key
	 * @return the read form with the revision number; nothing when no global variable of the current tenant has the key
	 *         and when the reader has no access level on it, so that the caller cannot tell the 2 cases apart
	 * @throws IllegalStateException when a stored ACL entry of the global variable is unreadable
	 */
	Optional<GlobalVariableView> read(UserPrincipal reader, String key) {
		return readWithLevel(reader, key, AccessLevel.VIEW);
	}

	/**
	 * Reads 1 global variable of the current tenant for a change, with the revision number that {@link #update} takes.
	 *
	 * @param sender the OpenCelium user who changes the global variable
	 * @param key    the global variable key
	 * @return the read form before the change; nothing when no global variable of the current tenant has the key and
	 *         when the sender has no access level on it, so that the caller cannot tell the 2 cases apart
	 * @throws ResourceAccessDeniedException without a key when the access level of the sender is below
	 *                                       {@link AccessLevel#EDIT}
	 * @throws IllegalStateException         when a stored ACL entry of the global variable is unreadable
	 */
	public Optional<GlobalVariableView> readForChange(UserPrincipal sender, String key) {
		return readWithLevel(sender, key, AccessLevel.EDIT);
	}

	/**
	 * Changes the name, the value, the description, the workflow limit, {@code secret} and the addresses of the global
	 * variable, and nothing else of it, in 1 conditional update: only when the access level of the sender on it contains
	 * {@link AccessLevel#EDIT} and the stored revision number is the given one. The global variable gets the next
	 * revision number. When the update matches nothing, the service reads the global variable again, so that the result
	 * tells a global variable that is gone or no longer open to the sender from one with another revision number.
	 * <p>
	 * A new secret goes into the secret storage before the update, and it is deleted again when the update keeps nothing.
	 * After the update, the service deletes the secret that the global variable does not name any more.
	 *
	 * @param sender   the OpenCelium user who changes the global variable
	 * @param key      the global variable key
	 * @param revision the revision number that the caller read
	 * @param fields   the fields after the change, which the caller examined against the global variable with the revision
	 *                 number, also for the workflows that use it; they keep the stored secret only when the global variable
	 *                 is secret already
	 * @return what the update did; core keeps nothing for each result other than {@link UpdateResult.Updated}
	 * @throws ResourceAccessDeniedException without a key when the update matched nothing and the access level of the
	 *                                       sender is below {@link AccessLevel#EDIT} now
	 */
	public UpdateResult update(UserPrincipal sender, String key, long revision, GlobalVariableFields fields) {
		boolean hasNewSecret = fields.secret() && !fields.keepsSecret();
		String newSecretId = hasNewSecret ? secrets.keep(sender.tenantId(), (String) fields.value()) : null;
		Optional<GlobalVariableDocument> before = Optional.empty();
		try {
			before = variables.updateWithAccessByKey(sender.userId(), key, revision, fields, newSecretId);
		}
		catch (DuplicateKeyException inUse) {
			return new UpdateResult.NameInUse();
		}
		finally {
			if (before.isEmpty()) {
				secrets.delete(sender.tenantId(), key, newSecretId);
			}
		}
		if (before.isEmpty()) {
			// Throws when the access level of the sender dropped below edit after the read.
			return readForChange(sender, key).isPresent() ? new UpdateResult.RevisionMismatch()
					: new UpdateResult.NotFound();
		}
		if (!fields.keepsSecret()) {
			secrets.delete(sender.tenantId(), key, before.get().secretId());
		}
		return new UpdateResult.Updated(changedViewOf(before.get(), fields, sender));
	}

	/**
	 * Lists the global variables of the OpenCelium user: those that it owns, and those with an ACL entry for it or for
	 * each OpenCelium user. The tenant admin gets this list too, and not each global variable of the tenant, see
	 * {@link #listAll}. The order is the order of the names, not case-sensitive.
	 *
	 * @param reader the OpenCelium user who lists
	 * @return the entries of the list; empty when the OpenCelium user has no global variable
	 * @throws IllegalStateException when a stored ACL entry of a global variable of the list is unreadable
	 */
	List<GlobalVariableListItem> list(UserPrincipal reader) {
		List<ListedVariable> found = new ArrayList<>();
		variables.forEachListed(reader.userId(), stored -> listedOf(reader, stored).ifPresent(found::add));
		return itemsOf(found);
	}

	/**
	 * Lists each global variable of the current tenant, of each owner, for the tenant admin, in the order and with the
	 * entries of {@link #list}. The endpoint lets no other OpenCelium user call it, and the access control would give
	 * another user no entry for a global variable without an access level.
	 *
	 * @param reader the tenant admin who lists
	 * @return the entries for the global variables of the current tenant; empty when the tenant has none
	 * @throws IllegalStateException when a stored ACL entry of a global variable of the tenant is unreadable
	 */
	List<GlobalVariableListItem> listAll(UserPrincipal reader) {
		List<ListedVariable> found = new ArrayList<>();
		variables.forEachOfTheTenant(stored -> listedOf(reader, stored).ifPresent(found::add));
		return itemsOf(found);
	}

	/**
	 * Deletes 1 global variable of the current tenant that no workflow uses, and then its secret. The sender needs the
	 * access level {@link AccessLevel#DELETE} on it. The access comes before the use, so that a sender who cannot delete
	 * the global variable does not learn that a workflow uses it.
	 *
	 * @param sender the OpenCelium user who deletes
	 * @param key    the global variable key
	 * @return what the delete did; the service deletes nothing for each result other than {@link DeleteResult.Deleted}
	 * @throws ResourceAccessDeniedException without a key when the access level of the sender is below
	 *                                       {@link AccessLevel#DELETE}; the service deletes nothing
	 */
	public DeleteResult delete(UserPrincipal sender, String key) {
		Optional<String> name = variables.findNameForDelete(sender.userId(), key);
		if (name.isPresent()) {
			UsingWorkflows using = use.workflowsUsing(sender, name.get(), List.of());
			if (!using.isEmpty()) {
				return new DeleteResult.InUse(using);
			}
			Optional<GlobalVariableDocument> deleted = variables.deleteWithAccessByKey(sender.userId(), key);
			if (deleted.isPresent()) {
				secrets.delete(sender.tenantId(), key, deleted.get().secretId());
				return new DeleteResult.Deleted();
			}
		}
		// Throws when the access level of the sender on the global variable is below delete.
		variables.findWithAccessByKey(sender.userId(), key)
			.ifPresent(stored -> access.require(sender.userId(), ruleOf(stored), AccessLevel.DELETE));
		return new DeleteResult.NotFound();
	}

	/**
	 * Gives the global variables of the current tenant with these names, of each owner, to the action, for the check of a
	 * workflow of an OpenCelium user. The action gets them 1 at a time and in no order. The read is 1 query for all names,
	 * and it decrypts no secret. A name is case-sensitive. The values of all global variables together can be too large
	 * for the memory, so the action must keep no value.
	 *
	 * @param user        the OpenCelium user whose access level counts
	 * @param workflowKey the key of the workflow, for the workflow limits; {@code null} for a workflow that has no key yet
	 * @param names       the names in the workflow; no name makes no query
	 * @param withValues  {@code true} when the action needs the values; without them, the values stay in the database
	 * @param action      gets each global variable with 1 of these names; it gets nothing for a name that no global
	 *                    variable of the current tenant has
	 * @throws IllegalStateException when a stored ACL entry or a stored value of 1 of these global variables is
	 *                               unreadable
	 */
	public void forEachForCheck(UserPrincipal user, String workflowKey, Set<String> names, boolean withValues,
			Consumer<GlobalVariableForCheck> action) {
		variables.forEachSummaryByNames(names, withValues, stored -> action
			.accept(forCheck(stored, workflowKey, canUse(access.levelOf(user.userId(), stored.rule())))));
	}

	/**
	 * Gives the global variables that a run can use to the action, 1 at a time and in no order. It decrypts no secret. A
	 * name is case-sensitive. The values of all global variables together can be too large for the memory, so the action
	 * must limit what it keeps.
	 *
	 * @param owner       the owner of the workflow, whose access levels the run uses
	 * @param workflowKey the key of the workflow, for the workflow limits
	 * @param names       the names in the workflow; no name makes no query
	 * @param action      gets each global variable of the current tenant among the names on which the owner has the access
	 *                    level {@link AccessLevel#EXECUTE} or a higher one and whose workflow limit permits the workflow. It
	 *                    gets nothing for each other name.
	 * @throws IllegalStateException when a stored ACL entry or a stored value of 1 of these global variables is
	 *                               unreadable
	 */
	public void forEachForRun(RunOwner owner, String workflowKey, Collection<String> names,
			Consumer<GlobalVariableForRun> action) {
		// Not Set.copyOf: a person can choose many names with 1 hash code, and only a HashSet stays fast then.
		variables.forEachSummaryByNames(new HashSet<>(names), true, stored -> {
			if (canUse(owner.levelOf(stored.rule())) && stored.permits(workflowKey)) {
				action.accept(new GlobalVariableForRun(stored.name(), StoredJson.fromStored(stored.storedValue()),
						stored.secret(), stored.addresses()));
			}
		});
	}

	/**
	 * Reads the owner and the stored ACL entries of the global variable, of any owner in the current tenant, for the
	 * share service. The read asks the access control for the access level {@link AccessLevel#ADMIN} of the sender.
	 */
	@Override
	public Optional<StoredAcl> readAcl(UserPrincipal sender, String key) {
		return variables.findStoredAccessByKey(key)
			.filter(stored -> access.require(sender.userId(), stored.rule(), AccessLevel.ADMIN).isPresent());
	}

	/**
	 * Replaces the stored ACL entries of the global variable for the share service, with the access condition for the
	 * access level {@link AccessLevel#ADMIN}, so a sender whose access level drops after the read writes nothing.
	 */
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

	private Optional<GlobalVariableView> readWithLevel(UserPrincipal reader, String key, AccessLevel needed) {
		return variables.findWithAccessByKey(reader.userId(), key)
			.flatMap(stored -> access.require(reader.userId(), ruleOf(stored), needed)
				.map(level -> viewOf(stored, usernameOf(stored.owner()), level)));
	}

	/**
	 * @param level the access level of an OpenCelium user on a global variable; nothing without access
	 * @return {@code true} when a node of a workflow of the OpenCelium user can name the global variable
	 */
	private static boolean canUse(Optional<AccessLevel> level) {
		return level.filter(found -> found.contains(AccessLevel.EXECUTE)).isPresent();
	}

	private static GlobalVariableForCheck forCheck(GlobalVariableSummary stored, String workflowKey, boolean usable) {
		return new GlobalVariableForCheck(stored.name(), usable, usable && stored.permits(workflowKey),
				stored.secret() != null, usable ? stored.addresses() : List.of(),
				usable ? StoredJson.fromStored(stored.storedValue()) : null);
	}

	/**
	 * The read form after the update, from the document that the update replaced and the new fields. It needs no second
	 * read, which could show a later change of another request.
	 */
	private GlobalVariableView changedViewOf(GlobalVariableDocument before, GlobalVariableFields fields,
			UserPrincipal sender) {
		AccessLevel level = access.levelOf(sender.userId(), ruleOf(before)).orElseThrow();
		return new GlobalVariableView(before.id(), fields.name(), shownValueOf(fields.secret(), fields.value()),
				fields.description(), fields.workflows(), fields.secret(), fields.addresses(),
				usernameOf(before.owner()), level, before.revision() + 1);
	}

	/** The entries in the order of the names, with 1 query for the usernames of all owners. */
	private List<GlobalVariableListItem> itemsOf(List<ListedVariable> found) {
		Map<String, String> usernames = users
			.usernamesOf(found.stream().map(listed -> listed.fields().owner()).collect(Collectors.toSet()));
		return found.stream()
			.sorted(Comparator.comparing(listed -> listed.fields().nameKey()))
			.map(listed -> listed.toItem(usernames.get(listed.fields().owner())))
			.toList();
	}

	/**
	 * The part of a stored global variable that a list needs. It holds no large value, because the values of all global
	 * variables of a list together can be too large for the memory.
	 *
	 * @return nothing when the reader has no access level on the global variable
	 */
	private Optional<ListedVariable> listedOf(UserPrincipal reader, GlobalVariableDocument stored) {
		return access.levelOf(reader.userId(), ruleOf(stored))
			.map(level -> new ListedVariable(stored.withoutValueAndAcl(), listedValueOf(stored), level));
	}

	/** @return the JSON text of the value; {@code null} when it is too large for a list */
	private String listedValueOf(GlobalVariableDocument stored) {
		String valueJson = json.writeValueAsString(shownValueOf(stored.hasSecret(), stored.value()));
		return valueJson.getBytes(StandardCharsets.UTF_8).length > LISTED_VALUE_MAX_BYTES ? null : valueJson;
	}

	private static AccessRule ruleOf(GlobalVariableDocument stored) {
		return StoredAclMapping.toRule(stored.owner(), stored.acl());
	}

	/** @return the current username; {@code null} when the current tenant has no user with the ID */
	private String usernameOf(String userId) {
		return users.usernamesOf(Set.of(userId)).get(userId);
	}

	private static GlobalVariableView viewOf(GlobalVariableDocument stored, String username, AccessLevel level) {
		return new GlobalVariableView(stored.id(), stored.name(), shownValueOf(stored.hasSecret(), stored.value()),
				stored.description(), stored.workflows(), stored.hasSecret(), stored.addresses(), username, level,
				stored.revision());
	}

	/** @return the value as each response shows it: the mask for a secret */
	private static Object shownValueOf(boolean secret, Object value) {
		return secret ? FieldRules.SECRET_MASK : value;
	}

	private static String newKey() {
		byte[] bytes = new byte[KEY_BYTES];
		RANDOM.nextBytes(bytes);
		return KEY_FORM.encodeToString(bytes);
	}

	/**
	 * An entry of a list before the read of the usernames.
	 *
	 * @param fields    the stored global variable without its value and its ACL entries
	 * @param valueJson the JSON text of the value; {@code null} when it is too large for a list
	 * @param level     the access level of the OpenCelium user who lists
	 */
	private record ListedVariable(GlobalVariableDocument fields, String valueJson, AccessLevel level) {

		/** @param owner the username of the owner, or {@code null} when the owner does not exist any more */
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
