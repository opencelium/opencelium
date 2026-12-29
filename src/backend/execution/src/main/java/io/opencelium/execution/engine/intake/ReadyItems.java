package io.opencelium.execution.engine.intake;

import io.opencelium.execution.ocel.PreparedExpression;

record ReadyItems(PreparedExpression expression, String path, int concurrency) {

}
