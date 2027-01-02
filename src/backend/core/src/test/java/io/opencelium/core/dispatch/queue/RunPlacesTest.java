package io.opencelium.core.dispatch.queue;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.IntStream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import io.opencelium.core.settings.SettingReader;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;

/**
 * The places of a core process for its open runs. The setting {@code runs.max-parallel} gives their number.
 * <ul>
 * <li>A run gets a place only while fewer runs than this number have one, also when many threads ask at the same time.</li>
 * <li>Each run has 1 place or none. The end of a run gives back its own place 1 time: 2 reports of the same end add no
 * place.</li>
 * <li>A change of the setting applies to the next run. A larger number gives more places at once. A smaller one takes no
 * place away, so the next run gets a place only when enough open runs ended.</li>
 * <li>A saved run of an earlier process gets a place in each case, because it started before this process.</li>
 * <li>A run that waits for a place of this process has no reason of the wait.</li>
 * </ul>
 */
@Timeout(30)
class RunPlacesTest {

	private static final Duration LONGEST_WAIT = Duration.ofSeconds(10);

	private final SettingReader settings = mock(SettingReader.class);

	private final RunPlaces places = new RunPlaces(settings);

	/** The value of the setting, which a test changes as an admin does. */
	private volatile int maxParallel;

	@BeforeEach
	void readTheSettingAtEachCall() {
		given(settings.integer("runs.max-parallel")).willAnswer(_ -> maxParallel);
	}

	@Test
	void takeGivesNoPlaceWhenAsManyRunsAsTheSettingHaveOne() {
		maxParallel = 2;

		assertThat(places.take("run-1")).as("the place of the first run").isTrue();
		assertThat(places.take("run-2")).as("the place of the second run").isTrue();
		assertThat(places.take("run-3")).as("the place of the third run").isFalse();
	}

	@Test
	void takeGivesThePlaceToTheNextRunWhenAnOpenRunGaveItBack() {
		maxParallel = 1;
		places.take("run-1");

		places.giveBack("run-1");

		assertThat(places.take("run-2")).as("the place of the next run").isTrue();
		assertThat(places.take("run-3")).as("the place of the run after it").isFalse();
	}

	/** The turn and the engine can both report the end of a run, and a run without a turn has no place. */
	@Test
	void giveBackAddsNoPlaceWhenTheRunHasNone() {
		maxParallel = 1;
		places.take("run-1");
		places.giveBack("run-1");

		places.giveBack("run-1");
		places.giveBack("run-without-a-place");

		assertThat(places.take("run-2")).as("the only place").isTrue();
		assertThat(places.take("run-3")).as("a second place").isFalse();
	}

	@Test
	void takeUsesOnlyOnePlaceWhenTheRunHasAPlaceAlready() {
		maxParallel = 2;
		places.take("run-1");

		assertThat(places.take("run-1")).as("a second place of the same run").isFalse();

		assertThat(places.take("run-2")).as("the place of the other run").isTrue();
		places.giveBack("run-1");
		assertThat(places.take("run-3")).as("the place that the first run gave back").isTrue();
		assertThat(places.take("run-4")).as("a third place").isFalse();
	}

	@Test
	void takeGivesMorePlacesAtOnceWhenAnAdminMakesTheSettingLarger() {
		maxParallel = 1;
		places.take("run-1");
		assertThat(places.take("run-2")).as("the place before the change").isFalse();

		maxParallel = 2;

		assertThat(places.take("run-2")).as("the place after the change").isTrue();
		assertThat(places.take("run-3")).as("a third place").isFalse();
	}

	@Test
	void takeGivesNoPlaceUntilEnoughRunsEndedWhenAnAdminMakesTheSettingSmaller() {
		maxParallel = 3;
		List.of("run-1", "run-2", "run-3").forEach(places::take);

		maxParallel = 1;

		assertThat(places.take("run-4")).as("a place while 3 runs are open").isFalse();
		places.giveBack("run-1");
		assertThat(places.take("run-4")).as("a place while 2 runs are open").isFalse();
		places.giveBack("run-2");
		assertThat(places.take("run-4")).as("a place while 1 run is open").isFalse();
		places.giveBack("run-3");
		assertThat(places.take("run-4")).as("a place while no run is open").isTrue();
	}

	@Test
	void takeGivesNoPlaceUntilEnoughRunsEndedWhenMoreSavedRunsThanTheSettingContinue() {
		maxParallel = 1;
		List.of("saved-1", "saved-2", "saved-3").forEach(places::takeForASavedRun);

		assertThat(places.isOneFree()).as("a free place while 3 saved runs are open").isFalse();
		places.giveBack("saved-1");
		places.giveBack("saved-2");
		assertThat(places.isOneFree()).as("a free place while 1 saved run is open").isFalse();
		assertThat(places.take("run-1")).as("a place while 1 saved run is open").isFalse();
		places.giveBack("saved-3");
		assertThat(places.isOneFree()).as("a free place while no saved run is open").isTrue();
		assertThat(places.take("run-1")).as("a place while no saved run is open").isTrue();
	}

	@Test
	void takeForASavedRunLeavesTheOtherPlacesFreeWhenTheSettingIsLarger() {
		maxParallel = 2;

		places.takeForASavedRun("saved-1");
		places.takeForASavedRun("saved-1");

		assertThat(places.take("saved-1")).as("a second place of the saved run").isFalse();
		assertThat(places.take("run-1")).as("the other place").isTrue();
		assertThat(places.take("run-2")).as("a third place").isFalse();
	}

	@Test
	void waitReasonIsEmptyWhenThisProcessHasNoFreePlace() {
		maxParallel = 1;
		places.take("run-1");

		assertThat(places.isOneFree()).as("a free place").isFalse();
		assertThat(places.waitReason()).as("the reason of the wait").isEmpty();
	}

	/** Each thread takes a place for a run of its own, and all of them start together. */
	@Test
	void takeGivesOnlyTheNumberOfTheSettingWhen200ThreadsAskAtTheSameTime() {
		maxParallel = 20;
		CountDownLatch start = new CountDownLatch(1);
		try (ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor()) {
			List<Future<Boolean>> results = IntStream.range(0, 200).mapToObj(number -> threads.submit(() -> {
				start.await();
				return places.take("run-" + number);
			})).toList();

			start.countDown();

			assertThat(results).allSatisfy(result -> assertThat(result).succeedsWithin(LONGEST_WAIT));
			assertThat(results.stream().filter(Future::resultNow)).as("the runs with a place").hasSize(20);
		}
	}

}
