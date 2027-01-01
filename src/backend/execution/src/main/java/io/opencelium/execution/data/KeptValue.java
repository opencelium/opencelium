package io.opencelium.execution.data;

import java.util.List;

/// `rounds` are the ones that select the result, from the outer LOOP to the inner one, after the `loops` LOOPs around the
/// round that keeps it. The last one of the result of a request is the number of the request.
record KeptValue(DataKey key, int loops, List<Integer> rounds, KeptResult result) {
}
