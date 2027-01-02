package io.opencelium.common.transport;

public record Heartbeat(String name, String version, WorkerPublicKeys publicKeys, long number) {

}
