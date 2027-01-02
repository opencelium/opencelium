package io.opencelium.core.workers.list;

import java.text.Normalizer;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.springframework.stereotype.Service;

import io.opencelium.common.text.TerminalText;
import io.opencelium.common.transport.Heartbeat;
import io.opencelium.core.user.UsernameLookup;
import io.opencelium.core.workers.WorkersForRuns;
import io.opencelium.core.workers.broker.BrokerConnectionService;

/// The worker list. A worker is in it from its first heartbeat, and its keys identify it.
@Service
class WorkerService implements WorkersForRuns {

	private static final Log log = LogFactory.getLog(WorkerService.class);

	private static final Duration TIME_IN_THE_LIST = Duration.ofHours(24);

	/// A false sender can make new keys for each heartbeat, so it must not fill the database.
	private static final int MOST_NEW_WORKERS = 100;

	private static final Pattern SPACES_IN_A_ROW = Pattern.compile(" {2,}");

	private final WorkersRepository workers;

	private final BrokerConnectionService broker;

	private final UsernameLookup users;

	private final Clock clock;

	WorkerService(WorkersRepository workers, BrokerConnectionService broker, UsernameLookup users, Clock clock) {
		this.workers = workers;
		this.broker = broker;
		this.users = users;
		this.clock = clock;
	}

	/// Takes a heartbeat with a correct proof. A number that is not higher than the last one of the worker changes
	/// nothing, because the heartbeat is old or a copy.
	void keep(Heartbeat heartbeat) {
		Instant now = clock.instant();
		var worker = new WorkerDocument(heartbeat.publicKeys().workerId(), heartbeat.name(), heartbeat.version(),
				heartbeat.publicKeys().encryptionKey(), heartbeat.publicKeys().signatureKey(), heartbeat.number(), now,
				now.plus(TIME_IN_THE_LIST), heartbeat.coreId());
		// The new one first: an add between the 2 writes then does not lose the heartbeat.
		if (workers.updateNew(worker, now)) {
			return;
		}
		if (workers.updateAdded(worker)) {
			// Only an added worker gets the key: a worker keeps the first one, so it must come from the core of its admin.
			if (!broker.coreId().equals(heartbeat.coreId())) {
				broker.sendCoreKey(worker.id());
			}
			return;
		}
		// A worker that left the list is a new one, so it needs a free place again.
		if (workers.countNew(now) < MOST_NEW_WORKERS) {
			workers.keepIfNewer(worker);
		}
	}

	List<ListedWorker> list() {
		Instant now = clock.instant();
		String coreId = broker.coreId();
		return workers.findListed(now)
			.stream()
			.map(worker -> new ListedWorker(worker.id(), worker.name(), worker.version(),
					WorkerState.of(worker, coreId, now).code(), worker.lastHeartbeatAt()))
			.toList();
	}

	@Override
	public boolean isConnectedToTheBroker() {
		return broker.isConnected();
	}

	@Override
	public boolean isAWorkerOnline() {
		Instant now = clock.instant();
		String coreId = broker.coreId();
		return workers.findListed(now)
			.stream()
			.anyMatch(worker -> WorkerState.of(worker, coreId, now) == WorkerState.ONLINE);
	}

	AddResult add(String adminId, String workerId) {
		Instant now = clock.instant();
		List<WorkerDocument> listed = workers.findListed(now);
		Optional<WorkerDocument> found = listed.stream().filter(worker -> worker.id().equals(workerId)).findFirst();
		if (found.isEmpty()) {
			return new AddResult.NotFound();
		}
		WorkerDocument worker = found.get();
		if (worker.expiresAt() == null) {
			return new AddResult.Added();
		}
		String name = comparedForm(worker.name());
		if (listed.stream()
			.anyMatch(other -> !other.id().equals(workerId) && comparedForm(other.name()).equals(name))) {
			return new AddResult.NameNotUnique();
		}
		// Before the write: after it, a failed lookup would give an error for a change that core made.
		String username = usernameOf(adminId);
		if (!workers.markAdded(workerId, worker.name(), now)) {
			// Another request added or removed the worker after the read, or a heartbeat changed its name.
			return add(adminId, workerId);
		}
		logChange(username, "added", worker);
		broker.sendCoreKey(workerId);
		return new AddResult.Added();
	}

	/// False when the list has no such worker. Core keeps nothing of it, so its next heartbeat makes it a new one.
	boolean remove(String adminId, String workerId) {
		String username = usernameOf(adminId);
		Optional<WorkerDocument> removed = workers.removeListed(workerId, clock.instant());
		removed.ifPresent(worker -> logChange(username, "removed", worker));
		return removed.isPresent();
	}

	private String usernameOf(String userId) {
		return users.usernamesOf(Set.of(userId)).getOrDefault(userId, userId);
	}

	/// A username can come from an IdP or a directory, so a control character in it must not forge another log line. The
	/// worker name is the last value, because a false worker can have a name that looks like the rest of the line.
	private static void logChange(String username, String done, WorkerDocument worker) {
		log.info(TerminalText.printable("The OpenCelium user " + username + " " + done + " the worker " + worker.id()
				+ " with the name " + worker.name() + "."));
	}

	/// So that a false worker cannot get a name that looks like the name of a real one. Lower case alone keeps "straße"
	/// and "STRASSE" apart, and the case change can give a character in another Unicode form.
	private static String comparedForm(String name) {
		String folded = Normalizer.normalize(name, Normalizer.Form.NFKC)
			.toLowerCase(Locale.ROOT)
			.toUpperCase(Locale.ROOT)
			.toLowerCase(Locale.ROOT);
		return SPACES_IN_A_ROW.matcher(Normalizer.normalize(folded, Normalizer.Form.NFKC)).replaceAll(" ");
	}

}
