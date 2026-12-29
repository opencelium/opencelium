package io.opencelium.core.trigger.cron;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.zone.ZoneOffsetTransition;
import java.time.zone.ZoneRules;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.jspecify.annotations.Nullable;

public final class CronRule {

	public static final int MAX_LENGTH = CronForm.MAX_LENGTH;

	private static final int SEARCHED_YEARS = 10;

	private final CronForm form;

	private final ZoneId zone;

	private final ZoneRules changes;

	private CronRule(CronForm form, ZoneId zone) {
		this.form = form;
		this.zone = zone;
		this.changes = zone.getRules();
	}

	/// Also empty for a correct form without a time in the 10 years after `now`, for example February 30.
	public static Optional<CronRule> parse(String text, ZoneId zone, Instant now) {
		return CronForm.read(text)
			.map(form -> new CronRule(form, zone))
			.filter(rule -> !rule.nextTimes(now, 1).isEmpty());
	}

	/// For a rule that passed [#parse] before. It can have no more time now, for example each February 29 that is a
	/// Sunday.
	public static CronRule ofASchedule(String text, ZoneId zone) {
		return CronForm.read(text)
			.map(form -> new CronRule(form, zone))
			.orElseThrow(() -> new IllegalStateException("The cron rule of a schedule has an incorrect form."));
	}

	/// `first` when the rule has no later time up to the moment. Each step halves the time between the 2, because a rule
	/// for each second can have millions of times in it.
	public Instant lastTime(Instant first, Instant until) {
		Instant last = first;
		Instant end = until;
		while (last.isBefore(end)) {
			Instant middle = last.plusSeconds(Duration.between(last, end).toSeconds() / 2);
			List<Instant> next = nextTimes(middle, 1);
			if (next.isEmpty() || next.getFirst().isAfter(until)) {
				end = middle;
			}
			else {
				last = next.getFirst();
			}
		}
		return last;
	}

	/// Only the times after the moment and at most 10 years after it, so the list can have fewer times than `most`.
	public List<Instant> nextTimes(Instant after, int most) {
		Instant end = after.atZone(zone).plusYears(SEARCHED_YEARS).toInstant();
		List<Instant> times = new ArrayList<>();
		Instant last = after;
		while (times.size() < most) {
			Instant next = form.eachHour() ? nextByElapsedTime(last, end) : nextOnTheClock(last);
			if (next == null || next.isAfter(end)) {
				break;
			}
			times.add(next);
			last = next;
		}
		return List.copyOf(times);
	}

	private @Nullable Instant nextOnTheClock(Instant after) {
		LocalDateTime next = nextInTheRule(lastTimeOfTheClock(after));
		if (next == null) {
			return null;
		}
		ZoneOffsetTransition change = changes.getTransition(next);
		// For a time that the clock shows twice, the zone rules give the offset of the first one.
		return change != null && change.isGap() ? change.getInstant() : next.toInstant(changes.getOffset(next));
	}

	/// While the clock shows a part of the night again, each time of that part is over.
	private LocalDateTime lastTimeOfTheClock(Instant after) {
		LocalDateTime clock = LocalDateTime.ofInstant(after, zone);
		ZoneOffsetTransition change = changes.getTransition(clock);
		return change != null && change.isOverlap() && !after.isBefore(change.getInstant())
				? justBefore(change.getDateTimeBefore()) : clock;
	}

	private @Nullable Instant nextByElapsedTime(Instant after, Instant end) {
		ZoneOffset offset = changes.getOffset(after);
		LocalDateTime next = nextInTheRule(LocalDateTime.ofInstant(after, offset));
		ZoneOffsetTransition change = changes.nextTransition(after);
		while (next != null && change != null && change.getInstant().isBefore(end)
				&& !next.isBefore(change.getDateTimeBefore())) {
			next = nextInTheRule(justBefore(change.getDateTimeAfter()));
			offset = change.getOffsetAfter();
			change = changes.nextTransition(change.getInstant());
		}
		return next == null ? null : next.toInstant(offset);
	}

	private @Nullable LocalDateTime nextInTheRule(LocalDateTime after) {
		LocalDateTime next = form.expression().next(after);
		LocalDateTime monday = form.mondayThe3rd() == null ? null : form.mondayThe3rd().next(after);
		if (monday == null || next != null && !monday.isBefore(next)) {
			return next;
		}
		// The day of the week of the rule can leave out Monday, and then it leaves out each Monday the 3rd.
		return monday.equals(form.expression().next(justBefore(monday))) ? monday : next;
	}

	/// The parser gives only times after its start, and the start must count here.
	private static LocalDateTime justBefore(LocalDateTime start) {
		return start.minusNanos(1);
	}

}
