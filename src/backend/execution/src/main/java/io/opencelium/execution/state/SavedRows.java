package io.opencelium.execution.state;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import org.jspecify.annotations.Nullable;

import io.opencelium.common.transport.CurrentRounds;
import io.opencelium.common.transport.IfBranch;
import io.opencelium.common.transport.NodeEndReport;
import io.opencelium.common.transport.NodeEndState;
import io.opencelium.common.transport.RequestCounts;

/// Reads the rows of the working file. Only the thread that writes calls it, because it has the connection.
final class SavedRows {

	private static final Comparator<Round> BY_LOOP_AND_NUMBER = Comparator.comparing(Round::loop)
		.thenComparingInt(Round::number);

	private SavedRows() {
	}

	static List<StoredRun> runs(Connection connection) throws SQLException {
		String sql = "SELECT id, tenant, restarts, crashes, started_at, (SELECT MAX(MAX(step.started_at,"
				+ " COALESCE(step.ended_at, 0))) FROM step WHERE step.run = run.id) AS last_step FROM run";
		try (PreparedStatement statement = connection.prepareStatement(sql); ResultSet row = statement.executeQuery()) {
			List<StoredRun> runs = new ArrayList<>();
			while (row.next()) {
				Instant started = time(row, "started_at");
				Instant lastStep = time(row, "last_step");
				Instant last = lastStep != null && (started == null || lastStep.isAfter(started)) ? lastStep : started;
				runs.add(new StoredRun(row.getString("id"), row.getString("tenant"), row.getInt("restarts"),
						row.getInt("crashes"), last));
			}
			return runs;
		}
	}

	static byte @Nullable [] jobMessage(Connection connection, String run) throws SQLException {
		try (PreparedStatement statement = ofTheRun(connection, "SELECT job_message FROM run WHERE id = ?", run);
				ResultSet row = statement.executeQuery()) {
			return row.next() ? row.getBytes("job_message") : null;
		}
	}

	static @Nullable SavedState stateOf(Connection connection, String run) throws SQLException {
		try (PreparedStatement statement = ofTheRun(connection,
				"SELECT job_message, started_at, restarts, used_run_time FROM run WHERE id = ?", run);
				ResultSet row = statement.executeQuery()) {
			if (!row.next()) {
				return null;
			}
			return new SavedState(row.getBytes("job_message"), time(row, "started_at"), row.getInt("restarts"),
					Duration.ofMillis(row.getLong("used_run_time")), steps(connection, run, values(connection, run)),
					endedRounds(connection, run));
		}
	}

	private static List<SavedStep> steps(Connection connection, String run, Map<Long, List<SavedValue>> values)
			throws SQLException {
		try (PreparedStatement statement = ofTheRun(connection, "SELECT * FROM step WHERE run = ? ORDER BY number", run);
				ResultSet row = statement.executeQuery()) {
			List<SavedStep> steps = new ArrayList<>();
			while (row.next()) {
				long number = row.getLong("number");
				String alias = row.getString("alias");
				List<Round> rounds = roundsOf(row.getString("rounds"));
				steps.add(new SavedStep(number, alias, rounds, time(row, "started_at"), integer(row, "loop_rounds"),
						row.getInt("open_request") == 1, progressOf(row), endOf(row, run, alias, rounds),
						values.getOrDefault(number, List.of())));
			}
			return steps;
		}
	}

	private static SavedProgress progressOf(ResultSet row) throws SQLException {
		Integer waitLength = integer(row, "wait_length");
		SavedTries tries = new SavedTries(row.getInt("tries"), row.getInt("repeats"), time(row, "wait_end"),
				waitLength == null ? null : Duration.ofMillis(waitLength), row.getBytes("last_error"),
				integer(row, "last_status_code"));
		return new SavedProgress(row.getBytes("calculated"), integer(row, "requests"), row.getInt("done"),
				row.getInt("failed"), row.getInt("login_failed") == 1, row.getBytes("request_errors"), tries);
	}

	private static @Nullable SavedEnd endOf(ResultSet row, String run, String alias, List<Round> rounds)
			throws SQLException {
		String state = row.getString("state");
		if (state == null) {
			return null;
		}
		String branch = row.getString("branch");
		Integer total = integer(row, "requests");
		RequestCounts requests = total == null ? null
				: new RequestCounts(total, row.getInt("done"), row.getInt("failed"));
		NodeEndReport report = new NodeEndReport(run, alias, NodeEndState.valueOf(state), integer(row, "status_code"),
				branch == null ? null : IfBranch.valueOf(branch), currentOf(rounds), row.getInt("repeats"), requests);
		return new SavedEnd(report, time(row, "ended_at"), row.getInt("accepted") == 1, row.getBytes("errors"));
	}

	private static CurrentRounds currentOf(List<Round> rounds) {
		return rounds.isEmpty() ? CurrentRounds.NONE
				: new CurrentRounds(rounds.getFirst().loop(), rounds.stream().map(Round::number).toList());
	}

	private static Map<Long, List<SavedValue>> values(Connection connection, String run) throws SQLException {
		try (PreparedStatement statement = ofTheRun(connection,
				"SELECT rounds, step, value FROM saved_value WHERE run = ?", run);
				ResultSet row = statement.executeQuery()) {
			Map<Long, List<SavedValue>> values = new HashMap<>();
			while (row.next()) {
				values.computeIfAbsent(row.getLong("step"), _ -> new ArrayList<>())
					.add(new SavedValue(roundsOf(row.getString("rounds")), row.getBytes("value")));
			}
			return values;
		}
	}

	private static Set<List<Round>> endedRounds(Connection connection, String run) throws SQLException {
		try (PreparedStatement statement = ofTheRun(connection, "SELECT rounds FROM ended_round WHERE run = ?", run);
				ResultSet row = statement.executeQuery()) {
			// A user can write many aliases with 1 hash code: only an order of the keys then keeps the set fast.
			Set<List<Round>> rounds = new TreeSet<>(SavedRows::compare);
			while (row.next()) {
				rounds.add(roundsOf(row.getString("rounds")));
			}
			return rounds;
		}
	}

	private static int compare(List<Round> one, List<Round> other) {
		for (int i = 0; i < Math.min(one.size(), other.size()); i++) {
			int byRound = BY_LOOP_AND_NUMBER.compare(one.get(i), other.get(i));
			if (byRound != 0) {
				return byRound;
			}
		}
		return Integer.compare(one.size(), other.size());
	}

	/// The form in which {@link WorkingFile} writes the rounds.
	private static List<Round> roundsOf(String text) {
		List<Round> rounds = new ArrayList<>();
		int start = 0;
		for (int end = text.indexOf(WorkingFile.END_OF_A_ROUND); end >= 0; end = text
			.indexOf(WorkingFile.END_OF_A_ROUND, start)) {
			int number = text.lastIndexOf(WorkingFile.START_OF_A_NUMBER, end);
			rounds.add(new Round(text.substring(start, number), Integer.parseInt(text.substring(number + 1, end))));
			start = end + 1;
		}
		return rounds;
	}

	private static PreparedStatement ofTheRun(Connection connection, String sql, String run) throws SQLException {
		PreparedStatement statement = connection.prepareStatement(sql);
		try {
			statement.setString(1, run);
			return statement;
		}
		catch (SQLException failure) {
			statement.close();
			throw failure;
		}
	}

	private static @Nullable Integer integer(ResultSet row, String column) throws SQLException {
		int value = row.getInt(column);
		return row.wasNull() ? null : value;
	}

	private static @Nullable Instant time(ResultSet row, String column) throws SQLException {
		long value = row.getLong(column);
		return row.wasNull() ? null : Instant.ofEpochMilli(value);
	}

}
