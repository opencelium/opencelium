package io.opencelium.core.trigger.schedule;

import io.opencelium.core.monitoring.RunsOfASchedule;

record ScheduleWithRuns(ScheduleView schedule, RunsOfASchedule runs, boolean paused) {

}
