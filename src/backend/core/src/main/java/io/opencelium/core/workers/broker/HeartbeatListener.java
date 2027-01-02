package io.opencelium.core.workers.broker;

/// Gets each heartbeat of the broker that comes to this core instance, before any check.
public interface HeartbeatListener {

	void read(byte[] message);

}
