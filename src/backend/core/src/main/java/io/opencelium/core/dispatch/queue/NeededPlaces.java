package io.opencelium.core.dispatch.queue;

import java.util.Optional;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

import io.opencelium.core.dispatch.job.RunJobs;
import io.opencelium.core.monitoring.WaitReason;
import io.opencelium.core.monitoring.WaitReasons;

/// The places that a run without its turn needs: the ones of this process, or with a broker the ones of the workers.
@Component
final class NeededPlaces implements WaitReasons {

	private final RunJobs jobs;

	private final Places ofThisProcess;

	private final Places onTheWorkers;

	NeededPlaces(RunJobs jobs, RunPlaces ofThisProcess, @Qualifier("workerPlaces") Places onTheWorkers) {
		this.jobs = jobs;
		this.ofThisProcess = ofThisProcess;
		this.onTheWorkers = onTheWorkers;
	}

	Places now() {
		return jobs.executesInCore() ? ofThisProcess : onTheWorkers;
	}

	boolean areOnTheWorkers(Places places) {
		return places == onTheWorkers;
	}

	@Override
	public Optional<WaitReason> current() {
		return now().waitReason();
	}

}
