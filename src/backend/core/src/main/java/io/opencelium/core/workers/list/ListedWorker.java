package io.opencelium.core.workers.list;

import java.time.Instant;

record ListedWorker(String id, String name, String version, String state, Instant lastHeartbeatAt) {

}
