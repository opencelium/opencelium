package io.opencelium.core.trigger.webhook;

public record ExpectedParameter(ParameterPlace in, String path, ParameterType type, boolean required) {

}
